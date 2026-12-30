package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import com.fintrack.transactions.application.port.in.PostDueTransactions;
import com.fintrack.transactions.infrastructure.EfetivacaoDeTransacoes;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0055: o job contra o banco de verdade e contra quem mexe na mesma linha. As ordens são forçadas por trava no banco,
 * como no {@code SaldoConcorrenteIT}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio, porque o job efetiva as pendentes de qualquer pessoa
@DirtiesContext
@Tag("concorrencia")
class EfetivacaoIT {

    private static final int TRAVA_DO_TESTE = 880_055;

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    TestClock relogio;

    @Autowired
    PostDueTransactions efetivacao;

    @Autowired
    EfetivacaoDeTransacoes job;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private record Sessao(String email, String access, String conta) {
    }

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(banco);
    }

    /** O que sobrou de outro caso não entra na rodada deste. */
    @BeforeEach
    void limpar() {
        jdbc().update("update transactions set deleted_at = now() where status = 'PENDING'");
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

    private static String idDe(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return r.body().split("\"id\":\"")[1].split("\"")[0];
    }

    private String token(String email) throws Exception {
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null)
                .body().split("\"accessToken\":\"")[1].split("\"")[0];
    }

    /** Pessoa nova com uma conta em reais de 100,00. */
    private Sessao entrar() throws Exception {
        String email = Cadastros.emailUnico();
        idDe(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null));
        String access = token(email);
        return new Sessao(email, access, idDe(pedir("POST", "/api/v1/accounts", "{\"type\":\"CHECKING\","
                + "\"name\":\"Teste\",\"openingBalance\":{\"amount\":\"100.00\",\"currency\":\"BRL\"}}", access,
                null)));
    }

    private String corpo(Sessao s, String valor, int emDias, Integer parcelas) {
        return "{\"accountId\":\"" + s.conta() + "\",\"amount\":{\"amount\":\"" + valor + "\",\"currency\":\"BRL\"},"
                + "\"direction\":\"DEBIT\",\"bookedAt\":\""
                + relogio.instant().plus(Duration.ofDays(emDias)).truncatedTo(ChronoUnit.SECONDS)
                + "\",\"description\":\"test-descricao-reservada\""
                + (parcelas == null ? "" : ",\"installments\":" + parcelas) + "}";
    }

    private String pendente(Sessao s, String valor) throws Exception {
        return idDe(pedir("POST", "/api/v1/transactions", corpo(s, valor, 10, null), s.access(), null));
    }

    private void passar(int dias) {
        relogio.avancar(Duration.ofDays(dias));
    }

    private Object coluna(String coluna, String id) {
        return jdbc().queryForObject("select " + coluna + " from transactions where id = ?::uuid", Object.class, id);
    }

    private String saldo(Sessao s) {
        return jdbc().queryForObject("select balance::text from accounts where id = ?::uuid", String.class,
                s.conta());
    }

    private void exigirInvariante(Sessao s) {
        assertThat(jdbc().queryForObject("select a.balance - a.opening_balance - coalesce((select sum(case "
                + "t.direction when 'CREDIT' then t.amount else -t.amount end) from transactions t where "
                + "t.account_id = a.id and t.deleted_at is null and t.status = 'POSTED'), 0) from accounts a "
                + "where a.id = ?::uuid", BigDecimal.class, s.conta())).isEqualByComparingTo("0");
    }

    private int efetivacoes(String id) {
        return jdbc().queryForObject("select count(*) from audit_log where action = 'TRANSACTION_POSTED' "
                + "and entity_id = ?::uuid", Integer.class, id);
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private int esperandoTrava() {
        return jdbc().queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    private Callable<Object> rodada() {
        return () -> efetivacao.postDue();
    }

    private Callable<Object> http(String metodo, String rota, String corpo, Sessao s, String etag) {
        return () -> pedir(metodo, rota, corpo, s.access(), etag).statusCode();
    }

    /** Segura a primeira escrita na tabela, deixa a segunda chegar a uma trava e solta as duas. */
    private List<Object> emFila(String tabela, Callable<Object> primeiro, Callable<Object> segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura before update on " + tabela + " for each row "
                    + "execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<Object> a = pool.submit(primeiro);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                Future<Object> b = pool.submit(segundo);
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

    /** Faz falhar no banco o que casar com a condição, enquanto a ação roda. */
    private void falhando(String evento, String tabela, String condicao, Callable<Object> acao) throws Exception {
        try (Connection c = banco.getConnection()) {
            sql(c, "create or replace function test_falha() returns trigger language plpgsql as "
                    + "$f$ begin raise exception 'falha de teste'; end $f$");
            sql(c, "create or replace trigger test_falha before " + evento + " on " + tabela + " for each row when ("
                    + condicao + ") execute function test_falha()");
            try {
                acao.call();
            } finally {
                sql(c, "drop trigger test_falha on " + tabela);
            }
        }
    }

    // ---- o job -----------------------------------------------------------------------------------------------------

    @Test
    void deve_mudar_o_saldo_em_uma_parcela_quando_um_mes_passa() throws Exception {
        // prova: o «Pronto quando» da fase, pelo job agendado · mata: job sem ligação com o caso de uso; SQL que não
        // muda status ou versão; saldo duas vezes; sem ShedLock
        Sessao s = entrar();
        idDe(pedir("POST", "/api/v1/transactions", corpo(s, "90.00", 0, 3), s.access(), null));
        assertThat(saldo(s)).isEqualTo("70.0000");

        passar(32);
        job.efetivar();

        assertThat(saldo(s)).isEqualTo("40.0000");
        String segunda = jdbc().queryForObject("select id::text from transactions where account_id = ?::uuid and "
                + "installment_number = 2", String.class, s.conta());
        assertThat(coluna("status", segunda)).isEqualTo("POSTED");
        assertThat(coluna("version", segunda)).isEqualTo(1L);
        assertThat(efetivacoes(segunda)).isEqualTo(1);
        assertThat(jdbc().queryForObject("select count(*) from audit_log where entity_id = ?::uuid and action = "
                + "'TRANSACTION_POSTED' and actor_user_id is null and coalesce(details::text, '') not like "
                + "'%30.00%'", Integer.class, segunda)).isEqualTo(1);
        assertThat(jdbc().queryForObject("select count(*) from shedlock where name = 'efetivacao-de-transacoes'",
                Integer.class)).isEqualTo(1);
        job.efetivar();
        assertThat(saldo(s)).isEqualTo("40.0000");
        exigirInvariante(s);
    }

    @Test
    void deve_efetivar_uma_vez_so_quando_duas_rodadas_correm_juntas() throws Exception {
        // prova: a efetivação é condicional no banco, sem depender do ShedLock · mata: update sem `status =
        // 'PENDING'`; mover o saldo sem ter gravado a linha
        Sessao s = entrar();
        String id = pendente(s, "30.00");
        passar(11);

        List<Object> r = emFila("accounts", rodada(), rodada());

        assertThat(r).containsExactly(1, 0);
        assertThat(saldo(s)).isEqualTo("70.0000");
        assertThat(efetivacoes(id)).isEqualTo(1);
        exigirInvariante(s);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_fechar_o_saldo_quando_a_exclusao_corre_com_o_job(boolean jobPrimeiro) throws Exception {
        // prova: nas duas ordens o saldo volta ao de abertura · mata: devolver pelo estado lido antes; efetivar a
        // apagada; conta antes da linha no job (deadlock)
        Sessao s = entrar();
        String id = pendente(s, "30.00");
        passar(11);
        Sessao agora = new Sessao(s.email(), token(s.email()), s.conta());
        Callable<Object> apagar = http("DELETE", "/api/v1/transactions/" + id, "", agora, null);

        List<Object> r = jobPrimeiro ? emFila("accounts", rodada(), apagar)
                : emFila("transactions", apagar, rodada());

        assertThat(r).containsExactlyElementsOf(jobPrimeiro ? List.of(1, 204) : List.of(204, 0));
        assertThat(saldo(s)).isEqualTo("100.0000");
        exigirInvariante(s);
    }

    @Test
    void deve_recusar_com_409_a_edicao_que_vem_atras_do_job() throws Exception {
        // prova: a versão sobe na efetivação · mata: versão parada (o PATCH move pela diferença do que leu pendente)
        Sessao s = entrar();
        String id = pendente(s, "30.00");
        passar(11);
        Sessao agora = new Sessao(s.email(), token(s.email()), s.conta());

        List<Object> r = emFila("accounts", rodada(), http("PATCH", "/api/v1/transactions/" + id,
                "{\"amount\":{\"amount\":\"50.00\",\"currency\":\"BRL\"}}", agora, "\"0\""));

        assertThat(r).containsExactly(1, 409);
        assertThat(saldo(s)).isEqualTo("70.0000");
        exigirInvariante(s);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_respeitar_a_edicao_que_chega_antes_do_job(boolean adiando) throws Exception {
        // prova: o job age sobre a linha como ficou · mata: efetivar pelo valor ou pela data da lista
        Sessao s = entrar();
        String id = pendente(s, "30.00");
        passar(11);
        Sessao agora = new Sessao(s.email(), token(s.email()), s.conta());
        String mudanca = adiando
                ? "{\"bookedAt\":\"" + relogio.instant().plus(Duration.ofDays(20)).truncatedTo(ChronoUnit.SECONDS)
                        + "\"}"
                : "{\"amount\":{\"amount\":\"50.00\",\"currency\":\"BRL\"}}";

        List<Object> r = emFila("transactions",
                http("PATCH", "/api/v1/transactions/" + id, mudanca, agora, "\"0\""), rodada());

        assertThat(r).containsExactly(200, adiando ? 0 : 1);
        assertThat(saldo(s)).isEqualTo(adiando ? "100.0000" : "50.0000");
        exigirInvariante(s);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_efetivar_e_soltar_a_categoria_excluida_no_meio(boolean jobPrimeiro) throws Exception {
        // prova: job contra a exclusão de categoria, nas duas ordens · mata: deadlock; job que regrava a categoria
        Sessao s = entrar();
        String categoria = idDe(pedir("POST", "/api/v1/categories",
                "{\"name\":\"Teste " + UUID.randomUUID() + "\",\"kind\":\"EXPENSE\"}", s.access(), null));
        String id = pendente(s, "30.00");
        jdbc().update("update transactions set category_id = ?::uuid, category_source = 'USER' where id = ?::uuid",
                categoria, id);
        passar(11);
        Sessao agora = new Sessao(s.email(), token(s.email()), s.conta());
        Callable<Object> excluir = http("DELETE", "/api/v1/categories/" + categoria, "", agora, null);

        List<Object> r = jobPrimeiro ? emFila("accounts", rodada(), excluir)
                : emFila("transactions", excluir, rodada());

        assertThat(r).containsExactlyElementsOf(jobPrimeiro ? List.of(1, 204) : List.of(204, 1));
        assertThat(coluna("status", id)).isEqualTo("POSTED");
        assertThat(coluna("category_id", id)).isNull();
        exigirInvariante(s);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nao_deve_criar_pendente_na_conta_que_esta_sendo_excluida(boolean parcelado) throws Exception {
        // prova: o que nasce pendente também espera a trava da conta · mata: só mover o saldo quando há efetivada
        Sessao s = entrar();

        List<Object> r = emFila("accounts", http("DELETE", "/api/v1/accounts/" + s.conta(), "", s, null),
                http("POST", "/api/v1/transactions", corpo(s, "30.00", 10, parcelado ? 3 : null), s, null));

        assertThat(r).containsExactly(204, 400);
        assertThat(jdbc().queryForObject("select count(*) from transactions where account_id = ?::uuid",
                Integer.class, s.conta())).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"linha", "trilha", "estouro"})
    void deve_efetivar_as_outras_quando_uma_falha_no_banco_e_ela_na_rodada_seguinte(String onde) throws Exception {
        // prova: uma transação por item, inteira · mata: uma transação só; a primeira falha interrompe; efetivada sem
        // saldo ou sem trilha
        Sessao ruim = entrar();
        Sessao boa = entrar();
        String a = pendente(ruim, "30.00");
        String b = pendente(boa, "30.00");
        passar(11);
        if (onde.equals("estouro")) {
            jdbc().update("update accounts set balance = -999999999999999.00 where id = ?::uuid", ruim.conta());
            efetivacao.postDue();
            assertThat(coluna("status", a)).isEqualTo("PENDING");
            jdbc().update("update accounts set balance = 100 where id = ?::uuid", ruim.conta());
        } else {
            boolean linha = onde.equals("linha");
            falhando(linha ? "update" : "insert", linha ? "transactions" : "audit_log",
                    linha ? "new.id = '" + a + "'" : "new.entity_id = '" + a + "'", () -> {
                        efetivacao.postDue();
                        return null;
                    });
            assertThat(coluna("status", a)).isEqualTo("PENDING");
            assertThat(saldo(ruim)).isEqualTo("100.0000");
        }
        assertThat(coluna("status", b)).isEqualTo("POSTED");
        assertThat(saldo(boa)).isEqualTo("70.0000");

        efetivacao.postDue();

        assertThat(coluna("status", a)).isEqualTo("POSTED");
        assertThat(saldo(ruim)).isEqualTo("70.0000");
        exigirInvariante(boa);
    }

    @Test
    void nao_deve_efetivar_de_conta_de_usuario_em_exclusao() throws Exception {
        // prova: PENDING_DELETION fica como está · mata: job sem olhar o usuário
        Sessao s = entrar();
        String id = pendente(s, "30.00");
        jdbc().update("update users set status = 'PENDING_DELETION', deleted_at = now() where email = ?::citext",
                s.email());
        passar(11);

        job.efetivar();

        assertThat(coluna("status", id)).isEqualTo("PENDING");
        assertThat(saldo(s)).isEqualTo("100.0000");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_efetivar_uma_vez_quando_a_correcao_de_categoria_corre_com_o_job(boolean jobPrimeiro) throws Exception {
        // prova: job contra o PUT de categoria, nas duas ordens · mata: deadlock; correção que regrava a pendente por
        // cima da efetivada; versão parada no job
        Sessao s = entrar();
        String categoria = idDe(pedir("POST", "/api/v1/categories",
                "{\"name\":\"Teste " + UUID.randomUUID() + "\",\"kind\":\"EXPENSE\"}", s.access(), null));
        String id = pendente(s, "30.00");
        passar(11);
        Sessao agora = new Sessao(s.email(), token(s.email()), s.conta());
        Callable<Object> corrigir = http("PUT", "/api/v1/transactions/" + id + "/category",
                "{\"categoryId\":\"" + categoria + "\"}", agora, "\"0\"");

        List<Object> r = jobPrimeiro ? emFila("accounts", rodada(), corrigir)
                : emFila("transactions", corrigir, rodada());

        assertThat(r).containsExactlyElementsOf(jobPrimeiro ? List.of(1, 409) : List.of(200, 1));
        assertThat(coluna("status", id)).isEqualTo("POSTED");
        assertThat(saldo(s)).isEqualTo("70.0000");
        exigirInvariante(s);
    }

    // ---- a criação -------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"tags", "trilha"})
    void nao_deve_deixar_resto_quando_a_tag_ou_a_trilha_das_parcelas_falha(String onde) throws Exception {
        // prova: as tags e a trilha são da mesma transação das linhas e do saldo · mata: tags ou trilha gravadas depois
        // do commit
        Sessao s = entrar();
        String corpo = corpo(s, "90.00", 0, 3).replace("\"installments\":3}",
                "\"installments\":3,\"tags\":[\"viagem\"]}");
        boolean tags = onde.equals("tags");
        falhando("insert", tags ? "transaction_tags" : "audit_log", tags ? "true" : "new.action = "
                + "'TRANSACTION_CREATED'", () -> {
                    assertThat(pedir("POST", "/api/v1/transactions", corpo, s.access(), null).statusCode())
                            .isEqualTo(500);
                    return null;
                });

        assertThat(jdbc().queryForObject("select count(*) from transactions where account_id = ?::uuid",
                Integer.class, s.conta())).isZero();
        assertThat(saldo(s)).isEqualTo("100.0000");
    }

    @Test
    void nao_deve_deixar_resto_quando_a_terceira_parcela_falha() throws Exception {
        // prova: as n linhas, o saldo e a trilha são uma transação · mata: uma transação por parcela
        Sessao s = entrar();

        falhando("insert", "transactions", "new.installment_number = 3", () -> {
            assertThat(pedir("POST", "/api/v1/transactions", corpo(s, "90.00", 0, 3), s.access(), null).statusCode())
                    .isEqualTo(500);
            return null;
        });

        assertThat(jdbc().queryForObject("select count(*) from transactions where account_id = ?::uuid",
                Integer.class, s.conta())).isZero();
        assertThat(saldo(s)).isEqualTo("100.0000");
        assertThat(jdbc().queryForObject("select count(*) from audit_log where action = 'TRANSACTION_CREATED' and "
                + "actor_user_id = (select id from users where email = ?::citext)", Integer.class, s.email()))
                .isZero();
    }
}
