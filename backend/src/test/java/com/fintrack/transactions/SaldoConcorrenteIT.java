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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * M-0049, seção 4.5 da fase e B9: dois pedidos no mesmo saldo. As ordens são forçadas por trava no banco, sem depender
 * de sorte; os casos de 20 threads × 5 vêm depois, como rede. Em todos vale a invariante
 * {@code balance = opening_balance + créditos − débitos} das efetivadas vivas.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class SaldoConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_049;
    private static final int THREADS = 20;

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

    private int esperandoTrava() {
        return new JdbcTemplate(banco).queryForObject("select count(*) from pg_stat_activity "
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

    /** Conta em reais com abertura de 100,00. */
    private String conta(String access) throws Exception {
        return idDe(pedir("POST", "/api/v1/accounts", "{\"type\":\"CHECKING\",\"name\":\"Teste\","
                + "\"openingBalance\":{\"amount\":\"100.00\",\"currency\":\"BRL\"}}", access, null));
    }

    private String categoria(String access) throws Exception {
        return idDe(pedir("POST", "/api/v1/categories",
                "{\"name\":\"Teste " + UUID.randomUUID() + "\",\"kind\":\"EXPENSE\"}", access, null));
    }

    private static String corpo(String conta, String valor, String direcao, String categoria) {
        return "{\"accountId\":\"" + conta + "\",\"amount\":{\"amount\":\"" + valor + "\",\"currency\":\"BRL\"},"
                + "\"direction\":\"" + direcao + "\",\"bookedAt\":\"2026-01-10T12:00:00Z\",\"description\":\"Teste\""
                + (categoria == null ? "" : ",\"categoryId\":\"" + categoria + "\"") + "}";
    }

    private Pedido lancar(String access, String conta, String valor, String direcao, String categoria) {
        return () -> pedir("POST", "/api/v1/transactions", corpo(conta, valor, direcao, categoria), access, null);
    }

    private Pedido editar(String access, String id, long versao, String json) {
        return () -> pedir("PATCH", "/api/v1/transactions/" + id, json, access, "\"" + versao + "\"");
    }

    private Pedido apagar(String access, String id) {
        return () -> pedir("DELETE", "/api/v1/transactions/" + id, "", access, null);
    }

    private static String valor(String valor) {
        return "{\"amount\":{\"amount\":\"" + valor + "\",\"currency\":\"BRL\"}}";
    }

    private String saldo(String conta) {
        return new JdbcTemplate(banco).queryForObject("select balance::text from accounts where id = ?::uuid",
                String.class, conta);
    }

    private int vivas(String conta) {
        return new JdbcTemplate(banco).queryForObject(
                "select count(*) from transactions where account_id = ?::uuid and deleted_at is null",
                Integer.class, conta);
    }

    private void exigirInvariante(String... contas) {
        for (String conta : contas) {
            assertThat(new JdbcTemplate(banco).queryForObject("select a.balance - a.opening_balance - coalesce((select "
                    + "sum(case t.direction when 'CREDIT' then t.amount else -t.amount end) from transactions t "
                    + "where t.account_id = a.id and t.deleted_at is null and t.status = 'POSTED'), 0) "
                    + "from accounts a where a.id = ?::uuid", java.math.BigDecimal.class, conta))
                    .as("saldo da conta %s contra as transações vivas", conta).isEqualByComparingTo("0");
        }
    }

    /**
     * Segura a primeira escrita na tabela, com as travas de linha que ela já tem, deixa a segunda chegar a uma trava e
     * solta as duas.
     */
    private List<HttpResponse<String>> emFila(String tabela, Pedido primeiro, Pedido segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura before update on " + tabela + " for each row "
                    + "execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(primeiro::enviar);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                Future<HttpResponse<String>> b = pool.submit(segundo::enviar);
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura on " + tabela);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Trava de fora a linha {@code presa}, manda o pedido e, com ele esperando nela, exige que a linha {@code livre}
     * ainda não esteja travada. É a prova da ordem, sem deadlock e sem sorte.
     */
    private HttpResponse<String> exigirOrdem(String tabelaPresa, String presa, String tabelaLivre, String livre,
            Pedido pedido) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection fora = banco.getConnection(); Connection sonda = banco.getConnection()) {
            fora.setAutoCommit(false);
            sql(fora, "select 1 from " + tabelaPresa + " where id = '" + presa + "' for no key update");
            Future<HttpResponse<String>> resposta;
            try {
                resposta = pool.submit(pedido::enviar);
                Awaits.PADRAO.until(() -> resposta.isDone() || esperandoTrava() >= 1);
                assertThat(resposta.isDone()).as("o pedido esperou a trava de %s", tabelaPresa).isFalse();
                // «no key update» não conflita com a trava que a chave estrangeira põe
                sql(sonda, "select 1 from " + tabelaLivre + " where id = '" + livre + "' for no key update nowait");
            } finally {
                fora.rollback();
            }
            return resposta.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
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

    private static List<Integer> status(List<HttpResponse<String>> respostas) {
        return respostas.stream().map(HttpResponse::statusCode).toList();
    }

    // ---- o saldo se soma no próprio UPDATE ------------------------------------------------------------------------

    @Test
    void deve_somar_o_lancamento_sobre_o_movimento_em_curso() throws Exception {
        // prova: 4.5 regra 1, UPDATE relativo · mata: ler o saldo, somar em Java e gravar o resultado (o movimento de
        // fora se perde)
        String access = entrar();
        String conta = conta(access);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        HttpResponse<String> r;
        try (Connection movimento = banco.getConnection()) {
            movimento.setAutoCommit(false);
            sql(movimento, "update accounts set balance = balance + 25 where id = '" + conta + "'");
            Future<HttpResponse<String>> lancamento =
                    pool.submit(lancar(access, conta, "10.00", "DEBIT", null)::enviar);
            Awaits.PADRAO.until(() -> lancamento.isDone() || esperandoTrava() >= 1);
            movimento.commit();
            r = lancamento.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        assertThat(saldo(conta)).isEqualTo("115.0000");
    }

    // ---- a mesma transação ----------------------------------------------------------------------------------------

    @Test
    void deve_gravar_uma_so_quando_duas_edicoes_chegam_com_a_mesma_etag() throws Exception {
        // prova: um 200 e um 409, e o saldo da que venceu · mata: comparar a versão em Java e gravar sem
        // «where version = ?»; mover o saldo antes de a escrita pegar
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());

        List<HttpResponse<String>> r = emFila("transactions", editar(access, id, 0, valor("30.00")),
                editar(access, id, 0, valor("50.00")));

        assertThat(status(r)).containsExactly(200, 409);
        assertThat(saldo(conta)).isEqualTo("70.0000");
        exigirInvariante(conta);
    }

    @Test
    void deve_desfazer_o_valor_novo_quando_a_exclusao_vem_atras_da_edicao() throws Exception {
        // prova: PATCH antes de DELETE; a exclusão desfaz o que a linha diz na hora de apagar · mata: DELETE que lê a
        // linha sem trava e desfaz o valor velho
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());

        List<HttpResponse<String>> r = emFila("accounts", editar(access, id, 0, valor("30.00")), apagar(access, id));

        assertThat(status(r)).containsExactly(200, 204);
        assertThat(saldo(conta)).isEqualTo("100.0000");
        exigirInvariante(conta);
    }

    @Test
    void deve_responder_404_a_edicao_que_vem_atras_da_exclusao() throws Exception {
        // prova: DELETE antes de PATCH · mata: edição sem «deleted_at is null» (200 e saldo movido numa apagada); 409
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());

        List<HttpResponse<String>> r = emFila("accounts", apagar(access, id), editar(access, id, 0, valor("30.00")));

        assertThat(status(r)).containsExactly(204, 404);
        assertThat(saldo(conta)).isEqualTo("100.0000");
    }

    @Test
    void deve_desfazer_uma_vez_so_quando_duas_exclusoes_chegam_juntas() throws Exception {
        // prova: a segunda é 404 · mata: exclusão sem «deleted_at is null»; desfazer a partir de uma leitura anterior
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());

        List<HttpResponse<String>> r = emFila("accounts", apagar(access, id), apagar(access, id));

        assertThat(status(r)).containsExactly(204, 404);
        assertThat(saldo(conta)).isEqualTo("100.0000");
    }

    // ---- contra a exclusão da conta -------------------------------------------------------------------------------

    @Test
    void deve_recusar_a_exclusao_da_conta_que_vem_atras_do_lancamento() throws Exception {
        // prova: D9 sob corrida · mata: ouvinte que confere antes de a linha da conta travar; sem ouvinte
        String access = entrar();
        String conta = conta(access);

        List<HttpResponse<String>> r = emFila("accounts", lancar(access, conta, "10.00", "DEBIT", null),
                () -> pedir("DELETE", "/api/v1/accounts/" + conta, "", access, null));

        assertThat(status(r)).containsExactly(201, 409);
        assertThat(saldo(conta)).isEqualTo("90.0000");
        assertThat(vivas(conta)).isEqualTo(1);
    }

    @Test
    void nao_deve_nascer_transacao_numa_conta_que_esta_sendo_excluida() throws Exception {
        // prova: 4.5 regra 1, zero linhas no saldo desfaz tudo · mata: ignorar o retorno do movimento; mover saldo sem
        // «deleted_at is null»; inserir numa transação de banco à parte
        String access = entrar();
        String conta = conta(access);

        List<HttpResponse<String>> r = emFila("accounts",
                () -> pedir("DELETE", "/api/v1/accounts/" + conta, "", access, null),
                lancar(access, conta, "10.00", "DEBIT", null));

        assertThat(status(r)).containsExactly(204, 400);
        assertThat(r.get(1).body()).contains("\"field\":\"accountId\"");
        assertThat(saldo(conta)).isEqualTo("100.0000");
        assertThat(vivas(conta)).isZero();
    }

    @Test
    void nao_deve_mudar_a_transacao_para_uma_conta_que_esta_sendo_excluida() throws Exception {
        // prova: o mesmo na troca de conta · mata: saldo da conta antiga devolvido e o da nova perdido
        String access = entrar();
        String origem = conta(access);
        String destino = conta(access);
        String id = idDe(lancar(access, origem, "10.00", "DEBIT", null).enviar());

        List<HttpResponse<String>> r = emFila("accounts",
                () -> pedir("DELETE", "/api/v1/accounts/" + destino, "", access, null),
                editar(access, id, 0, "{\"accountId\":\"" + destino + "\"}"));

        assertThat(status(r)).containsExactly(204, 400);
        assertThat(vivas(origem)).isEqualTo(1);
        assertThat(vivas(destino)).isZero();
        assertThat(saldo(origem)).isEqualTo("90.0000");
        assertThat(saldo(destino)).isEqualTo("100.0000");
    }

    // ---- a ordem única de trava -----------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    void deve_travar_a_transacao_antes_da_conta(String metodo) throws Exception {
        // prova: 4.5 regra 2, transactions e depois accounts · mata: travar ou mover o saldo antes de escrever a linha
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());
        Pedido pedido = metodo.equals("PATCH") ? editar(access, id, 0, valor("30.00")) : apagar(access, id);

        HttpResponse<String> r = exigirOrdem("transactions", id, "accounts", conta, pedido);

        assertThat(r.statusCode()).as(r.body()).isIn(200, 204);
        exigirInvariante(conta);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_travar_as_contas_na_ordem_do_id_quando_a_transacao_muda_de_conta(boolean daMaior) throws Exception {
        // prova: 4.5 regra 2, contas por id, nas duas direções · mata: a antiga primeiro (direção maior para menor); a
        // nova primeiro (menor para maior)
        String access = entrar();
        List<String> contas = new ArrayList<>(List.of(conta(access), conta(access)));
        Collections.sort(contas);
        String menor = contas.get(0);
        String maior = contas.get(1);
        String de = daMaior ? maior : menor;
        String para = daMaior ? menor : maior;
        String id = idDe(lancar(access, de, "10.00", "DEBIT", null).enviar());

        HttpResponse<String> r = exigirOrdem("accounts", menor, "accounts", maior,
                editar(access, id, 0, "{\"accountId\":\"" + para + "\"}"));

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(saldo(de)).isEqualTo("100.0000");
        assertThat(saldo(para)).isEqualTo("90.0000");
    }

    @Test
    void deve_travar_a_categoria_antes_da_transacao() throws Exception {
        // prova: a ordem com a categoria à frente (G4) · mata: escrever a linha e só então conferir a categoria, que é
        // deadlock com a exclusão dela
        String access = entrar();
        String conta = conta(access);
        String categoria = categoria(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        HttpResponse<String> r;
        try (Connection fora = banco.getConnection(); Connection sonda = banco.getConnection()) {
            fora.setAutoCommit(false);
            sql(fora, "select 1 from categories where id = '" + categoria + "' for update");
            Future<HttpResponse<String>> edicao =
                    pool.submit(editar(access, id, 0, "{\"categoryId\":\"" + categoria + "\"}")::enviar);
            try {
                Awaits.PADRAO.until(() -> edicao.isDone() || esperandoTrava() >= 1);
                assertThat(edicao.isDone()).as("a edição esperou a categoria").isFalse();
                sql(sonda, "select 1 from transactions where id = '" + id + "' for no key update nowait");
            } finally {
                fora.rollback();
            }
            r = edicao.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    // ---- contra a exclusão da categoria ---------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nao_deve_gravar_a_categoria_que_esta_sendo_excluida(boolean naCriacao) throws Exception {
        // prova: D9 sob corrida, exclusão primeiro · mata: conferir a categoria sem trava (a transação nasce apontando
        // para uma excluída)
        String access = entrar();
        String conta = conta(access);
        String categoria = categoria(access);
        String id = naCriacao ? null : idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());
        Pedido depois = naCriacao ? lancar(access, conta, "10.00", "DEBIT", categoria)
                : editar(access, id, 0, "{\"categoryId\":\"" + categoria + "\"}");

        List<HttpResponse<String>> r = emFila("categories",
                () -> pedir("DELETE", "/api/v1/categories/" + categoria, "", access, null), depois);

        assertThat(status(r)).containsExactly(204, 400);
        assertThat(r.get(1).body()).contains("\"field\":\"categoryId\"");
        assertThat(new JdbcTemplate(banco).queryForObject(
                "select count(*) from transactions where category_id = ?::uuid", Integer.class, categoria)).isZero();
        exigirInvariante(conta);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_soltar_a_categoria_da_transacao_que_a_ganhou_antes_da_exclusao(boolean naCriacao) throws Exception {
        // prova: D9 sob corrida, lançamento primeiro · mata: exclusão que não espera quem está gravando a categoria
        String access = entrar();
        String conta = conta(access);
        String categoria = categoria(access);
        String id = naCriacao ? null : idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());
        Pedido antes = naCriacao ? lancar(access, conta, "10.00", "DEBIT", categoria)
                : editar(access, id, 0,
                        "{\"categoryId\":\"" + categoria + "\",\"amount\":{\"amount\":\"30.00\",\"currency\":\"BRL\"}}");

        List<HttpResponse<String>> r = emFila("accounts", antes,
                () -> pedir("DELETE", "/api/v1/categories/" + categoria, "", access, null));

        assertThat(status(r)).containsExactly(naCriacao ? 201 : 200, 204);
        assertThat(new JdbcTemplate(banco).queryForList(
                "select category_id from transactions where account_id = ?::uuid", UUID.class, conta))
                .containsExactly((UUID) null);
        exigirInvariante(conta);
    }

    @Test
    void deve_recusar_a_edicao_da_descricao_que_vem_atras_da_exclusao_da_categoria() throws Exception {
        // prova: G3 sob corrida, a edição que leu a categoria antiga não a devolve · mata: uncategorize que não sobe a
        // versão; edição que grava sem conferi-la (a transação volta a apontar para a categoria excluída)
        String access = entrar();
        String conta = conta(access);
        String categoria = categoria(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", categoria).enviar());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<HttpResponse<String>> r;
        try (Connection trava = banco.getConnection()) {
            // segura a exclusão depois de o ouvinte já ter escrito a transação
            sql(trava, "create or replace function test_segura_trilha() returns trigger language plpgsql as "
                    + "$f$ begin if new.action = 'CATEGORY_DELETED' then perform pg_advisory_xact_lock("
                    + TRAVA_DO_TESTE + "); end if; return new; end $f$");
            sql(trava, "create or replace trigger test_segura_trilha before insert on audit_log for each row "
                    + "execute function test_segura_trilha()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> exclusao = pool.submit(
                        () -> pedir("DELETE", "/api/v1/categories/" + categoria, "", access, null));
                Awaits.PADRAO.until(() -> exclusao.isDone() || esperandoTrava() >= 1);
                Future<HttpResponse<String>> edicao =
                        pool.submit(editar(access, id, 0, "{\"description\":\"Teste Nova\"}")::enviar);
                Awaits.PADRAO.until(() -> edicao.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                r = List.of(exclusao.get(30, TimeUnit.SECONDS), edicao.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura_trilha on audit_log");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(status(r)).containsExactly(204, 409);
        assertThat(new JdbcTemplate(banco).queryForList(
                "select category_id from transactions where id = ?::uuid", UUID.class, id))
                .containsExactly((UUID) null);
        exigirInvariante(conta);
    }

    // ---- 20 threads × 5 (B9) ----------------------------------------------------------------------------------------

    @RepeatedTest(5)
    void deve_somar_vinte_lancamentos_simultaneos_na_mesma_conta() throws Exception {
        // prova: o «Pronto quando» da fase · mata: soma em Java; FOR UPDATE na conta depois do insert (deadlock, 500)
        String access = entrar();
        String conta = conta(access);
        List<Pedido> pedidos = IntStream.range(0, THREADS)
                .mapToObj(i -> lancar(access, conta, (i + 1) + ".00", i % 4 == 0 ? "CREDIT" : "DEBIT", null)).toList();

        assertThat(status(juntos(pedidos))).containsOnly(201);

        // créditos 1+5+9+13+17 = 45; débitos 210 − 45 = 165
        assertThat(saldo(conta)).isEqualTo("-20.0000");
        exigirInvariante(conta);
    }

    @RepeatedTest(5)
    void deve_aceitar_uma_so_de_vinte_edicoes_com_a_mesma_etag() throws Exception {
        // prova: B9 · mata: versão comparada fora do WHERE
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());
        List<Pedido> pedidos = IntStream.range(0, THREADS)
                .mapToObj(i -> editar(access, id, 0, valor((i + 20) + ".00"))).toList();

        List<Integer> r = status(juntos(pedidos));

        assertThat(r).containsOnly(200, 409).containsOnlyOnce(200);
        exigirInvariante(conta);
    }

    @RepeatedTest(5)
    void deve_manter_o_saldo_com_edicoes_e_exclusoes_da_mesma_transacao() throws Exception {
        // prova: PATCH contra DELETE · mata: desfazer duas vezes; editar a apagada; deadlock
        String access = entrar();
        String conta = conta(access);
        String id = idDe(lancar(access, conta, "10.00", "DEBIT", null).enviar());
        List<Pedido> pedidos = IntStream.range(0, THREADS)
                .mapToObj(i -> i % 2 == 0 ? apagar(access, id) : editar(access, id, 0, valor("30.00"))).toList();

        List<Integer> r = status(juntos(pedidos));

        assertThat(r).isSubsetOf(200, 204, 404, 409).containsOnlyOnce(204);
        assertThat(saldo(conta)).isEqualTo("100.0000");
        exigirInvariante(conta);
    }

    @RepeatedTest(5)
    void deve_deixar_a_conta_excluida_sem_transacao_ou_a_exclusao_recusada() throws Exception {
        // prova: lançamento contra exclusão da conta · mata: órfã numa conta excluída; 500
        String access = entrar();
        String conta = conta(access);
        List<Pedido> pedidos = new ArrayList<>(IntStream.range(0, THREADS - 1)
                .mapToObj(i -> lancar(access, conta, "1.00", "DEBIT", null)).toList());
        pedidos.add(THREADS / 2, () -> pedir("DELETE", "/api/v1/accounts/" + conta, "", access, null));

        List<HttpResponse<String>> r = juntos(pedidos);

        int exclusao = r.remove(THREADS / 2).statusCode();
        assertThat(exclusao).isIn(204, 409);
        if (exclusao == 204) {
            assertThat(status(r)).containsOnly(400);
            assertThat(vivas(conta)).isZero();
        } else {
            assertThat(status(r)).containsOnly(201);
            assertThat(vivas(conta)).isEqualTo(THREADS - 1);
        }
        exigirInvariante(conta);
    }

    @RepeatedTest(5)
    void deve_cruzar_vinte_trocas_de_conta_sem_deadlock() throws Exception {
        // prova: troca de conta cruzada · mata: contas travadas na ordem de/para (deadlock, 500); saldo de uma só
        String access = entrar();
        String a = conta(access);
        String b = conta(access);
        List<Pedido> pedidos = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            String de = i % 2 == 0 ? a : b;
            String para = i % 2 == 0 ? b : a;
            String id = idDe(lancar(access, de, (i + 1) + ".00", "DEBIT", null).enviar());
            pedidos.add(editar(access, id, 0, "{\"accountId\":\"" + para + "\"}"));
        }

        assertThat(status(juntos(pedidos))).containsOnly(200);

        // os ímpares (2+4+…+20 = 110) passaram para a; os pares (100), para b
        assertThat(saldo(a)).isEqualTo("-10.0000");
        assertThat(saldo(b)).isEqualTo("0.0000");
        exigirInvariante(a, b);
    }
}
