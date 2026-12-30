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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * M-0054, seção 4.5 da fase: a transferência contra o par contrário, o lançamento, a exclusão da conta e a exclusão das
 * duas pernas. As ordens são forçadas por trava no banco; os 20 × 5 vêm como rede.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class TransferenciaConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_054;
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

    /** As duas contas, na ordem do id, que é a de trava. */
    private List<String> duasContas(String access) throws Exception {
        List<String> contas = new ArrayList<>(List.of(conta(access), conta(access)));
        Collections.sort(contas);
        return contas;
    }

    private Pedido transferir(String access, String de, String para, String valor) {
        return () -> pedir("POST", "/api/v1/transfers", "{\"fromAccountId\":\"" + de + "\",\"toAccountId\":\"" + para
                + "\",\"amount\":{\"amount\":\"" + valor + "\",\"currency\":\"BRL\"},"
                + "\"bookedAt\":\"2026-01-10T12:00:00Z\",\"description\":\"Teste\"}", access, null);
    }

    private record Par(String debito, String credito) {

        /** As pernas na ordem do id. */
        List<String> emOrdem() {
            return Stream.of(debito, credito).sorted().toList();
        }
    }

    private static Par parDe(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return new Par(r.body().split("\"debit\":\\{\"id\":\"")[1].split("\"")[0],
                r.body().split("\"credit\":\\{\"id\":\"")[1].split("\"")[0]);
    }

    private Pedido excluirConta(String access, String conta) {
        return () -> pedir("DELETE", "/api/v1/accounts/" + conta, "", access, null);
    }

    /**
     * Segura o primeiro pedido na escrita da linha {@code linha}, com as travas que ele já tem, deixa o segundo chegar a
     * uma trava e solta os dois. A trava do teste é compartilhada: os dois não se esperam por causa dela.
     */
    private List<HttpResponse<String>> emFila(String tabela, String linha, Pedido primeiro, Pedido segundo)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin if new.id = '" + linha + "' then perform pg_advisory_xact_lock_shared("
                    + TRAVA_DO_TESTE + "); end if; return new; end $f$");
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

    // ---- o par contrário ------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_travar_as_contas_na_ordem_do_id_nas_duas_direcoes(boolean daMaior) throws Exception {
        // prova: 4.5 regra 2 · mata: origem primeiro (direção maior para menor); destino primeiro (menor para maior)
        String access = entrar();
        List<String> contas = duasContas(access);
        String de = contas.get(daMaior ? 1 : 0);
        String para = contas.get(daMaior ? 0 : 1);

        HttpResponse<String> r = exigirOrdem("accounts", contas.get(0), "accounts", contas.get(1),
                transferir(access, de, para, "10.00"));

        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        assertThat(saldo(de)).isEqualTo("90.0000");
        assertThat(saldo(para)).isEqualTo("110.0000");
    }

    @RepeatedTest(5)
    void deve_cruzar_transferencias_nas_duas_direcoes_sem_deadlock() throws Exception {
        // prova: A para B e B para A ao mesmo tempo · mata: ordem de trava pela direção; saldo lido e gravado em Java
        String access = entrar();
        List<String> contas = duasContas(access);

        List<HttpResponse<String>> r = juntos(IntStream.range(0, THREADS)
                .mapToObj(i -> transferir(access, contas.get(i % 2), contas.get((i + 1) % 2), i % 2 == 0 ? "3.00"
                        : "1.00"))
                .toList());

        assertThat(status(r)).containsOnly(201);
        assertThat(saldo(contas.get(0))).isEqualTo("80.0000");
        assertThat(saldo(contas.get(1))).isEqualTo("120.0000");
        exigirInvariante(contas.get(0), contas.get(1));
    }

    // ---- contra o lançamento e a exclusão da conta ----------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_somar_a_transferencia_e_o_lancamento_na_mesma_conta(boolean transferenciaPrimeiro) throws Exception {
        // prova: os dois movimentos ficam · mata: ler, somar em Java e gravar
        String access = entrar();
        List<String> contas = duasContas(access);
        Pedido par = transferir(access, contas.get(0), contas.get(1), "10.00");
        Pedido comum = lancar(access, contas.get(0), "5.00", "DEBIT", null);

        List<HttpResponse<String>> r = emFila("accounts", contas.get(0), transferenciaPrimeiro ? par : comum,
                transferenciaPrimeiro ? comum : par);

        assertThat(status(r)).containsExactly(201, 201);
        assertThat(saldo(contas.get(0))).isEqualTo("85.0000");
        assertThat(saldo(contas.get(1))).isEqualTo("110.0000");
        exigirInvariante(contas.get(0), contas.get(1));
    }

    @ParameterizedTest
    @CsvSource({"0, 0", "0, 1", "1, 0", "1, 1"})
    void deve_recusar_a_exclusao_da_conta_que_vem_atras_da_transferencia(int origem, int excluida) throws Exception {
        // prova: D9 nas duas pernas e nas duas ordens de id · mata: perna sem gravar antes do movimento da conta
        String access = entrar();
        List<String> contas = duasContas(access);

        List<HttpResponse<String>> r = emFila("accounts", contas.get(excluida),
                transferir(access, contas.get(origem), contas.get(1 - origem), "10.00"),
                excluirConta(access, contas.get(excluida)));

        assertThat(status(r)).containsExactly(201, 409);
        exigirInvariante(contas.get(0), contas.get(1));
        assertThat(vivas(contas.get(0))).isEqualTo(1);
        assertThat(vivas(contas.get(1))).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"0, 0", "0, 1", "1, 0", "1, 1"})
    void nao_deve_nascer_transferencia_com_conta_que_esta_sendo_excluida(int origem, int excluida) throws Exception {
        // prova: zero linhas desfaz o par e o outro movimento, no campo certo · mata: retorno do movimento ignorado;
        // campo fixo; uma perna ou um saldo ficando
        String access = entrar();
        List<String> contas = duasContas(access);

        List<HttpResponse<String>> r = emFila("accounts", contas.get(excluida),
                excluirConta(access, contas.get(excluida)),
                transferir(access, contas.get(origem), contas.get(1 - origem), "10.00"));

        assertThat(status(r)).containsExactly(204, 400);
        assertThat(r.get(1).body()).contains(origem == excluida ? "\"field\":\"fromAccountId\""
                : "\"field\":\"toAccountId\"");
        for (String conta : contas) {
            assertThat(vivas(conta)).isZero();
            assertThat(saldo(conta)).isEqualTo("100.0000");
        }
    }

    // ---- atomicidade no banco -------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"transactions, new.direction = 'CREDIT'", "audit_log, new.action = 'TRANSACTION_CREATED'"})
    void nao_deve_sobrar_nada_quando_a_segunda_perna_ou_a_trilha_falha(String tabela, String quando)
            throws Exception {
        // prova: o par, os saldos e a trilha são uma transação de banco só · mata: uma transação por perna; trilha
        // gravada depois do commit
        String access = entrar();
        List<String> contas = duasContas(access);

        try (Connection c = banco.getConnection()) {
            sql(c, "create or replace function test_falha() returns trigger language plpgsql as $f$ begin if "
                    + quando + " then raise exception 'test-falha'; end if; return new; end $f$");
            sql(c, "create trigger test_falha before insert on " + tabela + " for each row execute function "
                    + "test_falha()");
            try {
                assertThat(transferir(access, contas.get(0), contas.get(1), "10.00").enviar().statusCode())
                        .isEqualTo(500);
            } finally {
                sql(c, "drop trigger test_falha on " + tabela);
            }
        }

        for (String conta : contas) {
            assertThat(vivas(conta)).isZero();
            assertThat(saldo(conta)).isEqualTo("100.0000");
        }
    }

    // ---- as duas pernas -------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_travar_as_pernas_pelo_id_e_antes_das_contas_na_exclusao(boolean pelaMaior) throws Exception {
        // prova: transactions por id e depois accounts · mata: travar a perna pedida primeiro; saldo antes da segunda
        // linha
        String access = entrar();
        List<String> contas = duasContas(access);
        Par par = parDe(transferir(access, contas.get(0), contas.get(1), "10.00").enviar());
        String menor = par.emOrdem().get(0);
        String maior = par.emOrdem().get(1);
        String pedida = pelaMaior ? maior : menor;

        HttpResponse<String> r = exigirOrdem("transactions", menor, "transactions", maior, apagar(access, pedida));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(204);

        Par outro = parDe(transferir(access, contas.get(0), contas.get(1), "10.00").enviar());
        r = exigirOrdem("transactions", outro.emOrdem().get(1), "accounts", contas.get(0),
                apagar(access, pelaMaior ? outro.emOrdem().get(1) : outro.emOrdem().get(0)));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
        exigirInvariante(contas.get(0), contas.get(1));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_dar_um_204_e_um_404_quando_as_duas_pernas_sao_apagadas_juntas(boolean debitoPrimeiro) throws Exception {
        // prova: sem deadlock, e o saldo volta uma vez só · mata: cada exclusão trava a sua perna primeiro (500);
        // «update pelo grupo» sem «deleted_at is null» (dois 204 e saldo em dobro)
        String access = entrar();
        List<String> contas = duasContas(access);
        Par par = parDe(transferir(access, contas.get(0), contas.get(1), "10.00").enviar());
        Pedido debito = apagar(access, par.debito());
        Pedido credito = apagar(access, par.credito());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<HttpResponse<String>> r;
        try (Connection fora = banco.getConnection()) {
            fora.setAutoCommit(false);
            sql(fora, "select 1 from transactions where id = '" + par.emOrdem().get(0) + "' for no key update");
            Future<HttpResponse<String>> a = pool.submit((debitoPrimeiro ? debito : credito)::enviar);
            Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
            Future<HttpResponse<String>> b = pool.submit((debitoPrimeiro ? credito : debito)::enviar);
            Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
            fora.rollback();
            r = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertThat(status(r)).containsExactlyInAnyOrder(204, 404);
        assertThat(saldo(contas.get(0))).isEqualTo("100.0000");
        assertThat(saldo(contas.get(1))).isEqualTo("100.0000");
        exigirInvariante(contas.get(0), contas.get(1));
    }

    @RepeatedTest(5)
    void deve_desfazer_uma_vez_so_com_vinte_exclusoes_das_duas_pernas() throws Exception {
        // prova: idem, sem ordem forçada · mata: os mesmos
        String access = entrar();
        List<String> contas = duasContas(access);
        Par par = parDe(transferir(access, contas.get(0), contas.get(1), "10.00").enviar());

        List<HttpResponse<String>> r = juntos(IntStream.range(0, THREADS)
                .mapToObj(i -> apagar(access, i % 2 == 0 ? par.debito() : par.credito())).toList());

        assertThat(status(r)).filteredOn(s -> s == 204).hasSize(1);
        assertThat(status(r)).filteredOn(s -> s != 204).containsOnly(404);
        assertThat(saldo(contas.get(0))).isEqualTo("100.0000");
        assertThat(saldo(contas.get(1))).isEqualTo("100.0000");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "true  | {\"notes\":\"test-nota\"}", "false | {\"notes\":\"test-nota\"}",
        "true  | {\"tags\":[\"test-tag\"]}", "false | {\"tags\":[\"test-tag\"]}"})
    void deve_serializar_a_nota_de_uma_perna_com_a_exclusao_pela_outra(boolean edicaoPrimeiro, String mudanca)
            throws Exception {
        // prova: quem chega depois vê o resultado do primeiro, sem 500 · mata: exclusão pela versão lida antes;
        // edição de perna apagada devolvendo 200
        String access = entrar();
        List<String> contas = duasContas(access);
        Par par = parDe(transferir(access, contas.get(0), contas.get(1), "10.00").enviar());
        // edita a de id maior, que a exclusão toma por último, e apaga pela outra
        String menor = par.emOrdem().get(0);
        String maior = par.emOrdem().get(1);
        Pedido edicao = editar(access, maior, 0, mudanca);
        Pedido exclusao = apagar(access, menor);

        List<HttpResponse<String>> r = emFila("transactions", maior, edicaoPrimeiro ? edicao : exclusao,
                edicaoPrimeiro ? exclusao : edicao);

        if (edicaoPrimeiro) {
            assertThat(status(r)).containsExactly(200, 204);
        } else {
            assertThat(r.get(0).statusCode()).isEqualTo(204);
            assertThat(r.get(1).statusCode()).isIn(404, 409);
        }
        assertThat(vivas(contas.get(0)) + vivas(contas.get(1))).isZero();
        exigirInvariante(contas.get(0), contas.get(1));
    }

    @ParameterizedTest
    @CsvSource({"true, 0", "true, 1", "false, 0", "false, 1"})
    void deve_apagar_o_par_e_deixar_excluir_a_conta_da_outra_perna(boolean contaPrimeiro, int excluida)
            throws Exception {
        // prova: exclusão da perna contra a da conta da outra, nas duas ordens · mata: ouvinte da conta que não vê as
        // linhas vivas; exclusão do par em duas transações de banco
        String access = entrar();
        List<String> contas = duasContas(access);
        Par par = parDe(transferir(access, contas.get(0), contas.get(1), "10.00").enviar());
        Pedido conta = excluirConta(access, contas.get(excluida));
        // apaga pela perna que está na outra conta
        Pedido perna = apagar(access, excluida == 0 ? par.credito() : par.debito());

        List<HttpResponse<String>> r = emFila("accounts", contas.get(excluida), contaPrimeiro ? conta : perna,
                contaPrimeiro ? perna : conta);

        assertThat(status(r)).containsExactlyElementsOf(contaPrimeiro ? List.of(409, 204) : List.of(204, 204));
        assertThat(saldo(contas.get(0))).isEqualTo("100.0000");
        assertThat(saldo(contas.get(1))).isEqualTo("100.0000");
    }
}
