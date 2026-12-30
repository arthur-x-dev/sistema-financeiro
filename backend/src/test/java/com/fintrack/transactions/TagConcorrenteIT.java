package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0053: a mesma tag nova em pedidos simultâneos, a ordem de gravação das tags e o {@code PATCH} de tags contra
 * outro pedido na mesma transação. As ordens são forçadas por trava no banco; os 20 × 5 vêm como rede.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class TagConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_053;
    private static final int THREADS = 20;
    private static final String ROTA = "/api/v1/transactions";

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private interface Pedido {
        HttpResponse<String> enviar() throws Exception;
    }

    private HttpResponse<String> pedir(String metodo, String rota, String corpo, String access, String etag)
            throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .method(metodo, HttpRequest.BodyPublishers.ofString(corpo))
                .header("Content-Type", "application/json");
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        if (etag != null) {
            pedido.header("If-Match", etag);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private static JdbcTemplate jdbc() {
        return new JdbcTemplate(banco);
    }

    private int esperandoTrava() {
        return jdbc().queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    private String entrar() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null)
                .body().split("\"accessToken\":\"")[1].split("\"")[0];
    }

    private static String idDe(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return r.body().split("\"id\":\"")[1].split("\"")[0];
    }

    private String conta(String access) throws Exception {
        return idDe(pedir("POST", "/api/v1/accounts", "{\"type\":\"CHECKING\",\"name\":\"Teste\","
                + "\"openingBalance\":{\"amount\":\"100.00\",\"currency\":\"BRL\"}}", access, null));
    }

    private static String lista(String... tags) {
        return tags.length == 0 ? "[]" : "[\"" + String.join("\",\"", tags) + "\"]";
    }

    private Pedido lancar(String access, String conta, String... tags) {
        return () -> pedir("POST", ROTA, "{\"accountId\":\"" + conta + "\",\"amount\":{\"amount\":\"1.00\","
                + "\"currency\":\"BRL\"},\"direction\":\"DEBIT\",\"bookedAt\":\"2026-01-10T12:00:00Z\","
                + "\"description\":\"Teste\",\"tags\":" + lista(tags) + "}", access, null);
    }

    private Pedido editar(String access, String id, String json) {
        return () -> pedir("PATCH", ROTA + "/" + id, json, access, "\"0\"");
    }

    private Pedido marcar(String access, String id, String... tags) {
        return editar(access, id, "{\"tags\":" + lista(tags) + "}");
    }

    private Pedido apagar(String access, String id) {
        return () -> pedir("DELETE", ROTA + "/" + id, "", access, null);
    }

    private static List<String> tagsDe(String transacao) {
        return jdbc().queryForList("select t.name from transaction_tags tt join tags t on t.id = tt.tag_id "
                + "where tt.transaction_id = ?::uuid order by lower(t.name)", String.class, transacao);
    }

    /** As linhas de {@code tags} do dono da conta. */
    private static List<String> tagsDoDono(String conta) {
        return jdbc().queryForList("select name from tags where user_id = (select user_id from accounts "
                + "where id = ?::uuid) order by lower(name)", String.class, conta);
    }

    /** Todos largam juntos. */
    private List<HttpResponse<String>> juntos(List<Pedido> pedidos) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<HttpResponse<String>>> futuros = pedidos.stream().map(p -> pool.submit(() -> {
                largada.await();
                return p.enviar();
            })).toList();
            largada.countDown();
            List<HttpResponse<String>> respostas = new ArrayList<>();
            for (Future<HttpResponse<String>> f : futuros) {
                respostas.add(f.get(60, TimeUnit.SECONDS));
            }
            return respostas;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Manda o primeiro, espera-o numa trava, manda o segundo, espera-o também e solta. */
    private List<HttpResponse<String>> emOrdem(Connection trava, String solta, Pedido primeiro, Pedido segundo)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<HttpResponse<String>> a = pool.submit(primeiro::enviar);
            Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
            Future<HttpResponse<String>> b = pool.submit(segundo::enviar);
            Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
            sql(trava, solta);
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            sql(trava, solta);
            pool.shutdownNow();
        }
    }

    /** Segura a primeira escrita pelo gatilho dado, que espera a trava do teste. */
    private List<HttpResponse<String>> emFila(String tabela, String quando, String condicao, Pedido primeiro,
            Pedido segundo) throws Exception {
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin if " + condicao + " then perform pg_advisory_xact_lock_shared(" + TRAVA_DO_TESTE
                    + "); end if; return new; end $f$");
            sql(trava, "create or replace trigger test_segura " + quando + " on " + tabela + " for each row "
                    + "execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                return emOrdem(trava, "select pg_advisory_unlock_all()", primeiro, segundo);
            } finally {
                sql(trava, "drop trigger test_segura on " + tabela);
            }
        }
    }

    private static List<Integer> status(List<HttpResponse<String>> respostas) {
        return respostas.stream().map(HttpResponse::statusCode).toList();
    }

    @RepeatedTest(5)
    void deve_criar_uma_linha_so_para_a_mesma_tag_nova_em_vinte_pedidos() throws Exception {
        // prova: uma linha, vinte vínculos, a mesma grafia nas vinte respostas e nenhum 500; uma conta por pedido,
        // para a trava de saldo não os pôr em fila · mata: procurar e depois inserir; único por nome com caixa;
        // vincular só o que o insert devolveu; a resposta com a grafia enviada
        String access = entrar();
        List<String> contas = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            contas.add(conta(access));
        }
        String[] grafias = {"Nova", "NOVA", "nova"};

        List<HttpResponse<String>> respostas = juntos(IntStream.range(0, THREADS)
                .mapToObj(i -> lancar(access, contas.get(i), grafias[i % 3])).toList());

        assertThat(status(respostas)).containsOnly(201);
        assertThat(tagsDoDono(contas.get(0))).singleElement().satisfies(nome -> assertThat(respostas)
                .allSatisfy(r -> assertThat(r.body()).contains("\"tags\":[\"" + nome + "\"]")));
        assertThat(respostas).allSatisfy(r -> assertThat(tagsDe(idDe(r))).hasSize(1));
    }

    @Test
    void deve_gravar_as_tags_novas_na_mesma_ordem_em_pedidos_de_ordem_oposta() throws Exception {
        // prova: ordem fixa de gravação, sem olhar a caixa. O primeiro pedido para antes da segunda tag, já com a
        // primeira gravada · mata: gravar na ordem do pedido; ordenar pelo texto com caixa (deadlock, um 500);
        // procurar e depois inserir (23505)
        String access = entrar();
        String uma = conta(access);
        String outra = conta(access);

        List<HttpResponse<String>> respostas = emFila("tags", "before insert",
                "exists (select 1 from tags where user_id = new.user_id)",
                lancar(access, uma, "alfa", "BETA"), lancar(access, outra, "beta", "ALFA"));

        assertThat(status(respostas)).containsExactly(201, 201);
        assertThat(tagsDoDono(uma)).hasSize(2);
        for (HttpResponse<String> r : respostas) {
            assertThat(tagsDe(idDe(r))).hasSize(2);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_tomar_conta_e_tag_na_mesma_ordem_no_lancamento_e_na_edicao(boolean edicaoPrimeiro) throws Exception {
        // prova: a tag vem depois da conta nos dois caminhos · mata: tag antes do saldo num só (deadlock numa das duas
        // chegadas)
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta).enviar());
        Pedido edicao = editar(access, id, "{\"amount\":{\"amount\":\"2.00\",\"currency\":\"BRL\"},"
                + "\"tags\":[\"nova\"]}");
        Pedido lancamento = lancar(access, conta, "nova");

        List<HttpResponse<String>> respostas;
        try (Connection fora = banco.getConnection()) {
            fora.setAutoCommit(false);
            sql(fora, "select 1 from accounts where id = '" + conta + "' for no key update");
            respostas = emOrdem(fora, "rollback", edicaoPrimeiro ? edicao : lancamento,
                    edicaoPrimeiro ? lancamento : edicao);
        }

        assertThat(status(respostas)).containsExactlyInAnyOrder(200, 201);
        assertThat(tagsDe(id)).containsExactly("nova");
        assertThat(tagsDoDono(conta)).containsExactly("nova");
    }

    @Test
    void deve_dar_409_a_segunda_edicao_de_tags_da_mesma_versao_sem_tocar_nas_dela() throws Exception {
        // prova: as tags são da versão vencedora · mata: tags gravadas antes do update com versão, fora da transação
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "antes").enviar());

        List<HttpResponse<String>> respostas = emFila("transactions", "before update", "true",
                marcar(access, id, "um"), marcar(access, id, "dois"));

        assertThat(status(respostas)).containsExactly(200, 409);
        assertThat(tagsDe(id)).containsExactly("um");
        assertThat(tagsDoDono(conta)).containsExactly("antes", "um");
    }

    @RepeatedTest(5)
    void deve_aceitar_uma_so_de_vinte_edicoes_de_tags_da_mesma_versao() throws Exception {
        // prova: idem, sem ordem forçada · mata: PATCH de tags que não passa pela versão; vínculos somados
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta).enviar());

        List<HttpResponse<String>> respostas = juntos(IntStream.range(0, THREADS)
                .mapToObj(i -> marcar(access, id, "comum", "so-" + i)).toList());

        assertThat(status(respostas)).filteredOn(s -> s == 200).hasSize(1);
        assertThat(status(respostas)).filteredOn(s -> s != 200).containsOnly(409);
        assertThat(tagsDe(id)).hasSize(2).contains("comum");
        assertThat(tagsDoDono(conta)).containsExactlyElementsOf(tagsDe(id));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_serializar_a_edicao_de_tags_com_a_exclusao_da_transacao(boolean edicaoPrimeiro) throws Exception {
        // prova: quem chega depois vê o resultado do primeiro, sem 500 · mata: vínculo gravado antes de a linha da
        // transação ser tomada; edição de transação excluída criando tag
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta).enviar());
        Pedido edicao = marcar(access, id, "tarde");
        Pedido exclusao = apagar(access, id);

        List<HttpResponse<String>> respostas = emFila("transactions", "before update", "true",
                edicaoPrimeiro ? edicao : exclusao, edicaoPrimeiro ? exclusao : edicao);

        if (edicaoPrimeiro) {
            assertThat(status(respostas)).containsExactly(200, 204);
            assertThat(tagsDoDono(conta)).containsExactly("tarde");
        } else {
            assertThat(respostas.get(0).statusCode()).isEqualTo(204);
            assertThat(respostas.get(1).statusCode()).isIn(404, 409);
            assertThat(tagsDoDono(conta)).isEmpty();
        }
    }
}
