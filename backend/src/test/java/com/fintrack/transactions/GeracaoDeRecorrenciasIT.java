package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import com.fintrack.transactions.application.port.in.CreateRecurrence;
import com.fintrack.transactions.application.port.in.DeleteRecurrence;
import com.fintrack.transactions.application.port.in.GenerateDueTransactions;
import com.fintrack.transactions.application.port.in.UpdateRecurrence;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import com.fintrack.transactions.infrastructure.GeracaoDeRecorrencias;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0056: o job das recorrências contra o banco de verdade e contra quem mexe na mesma linha. As ordens são forçadas por
 * trava no banco, como no {@code EfetivacaoIT}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio, porque o job lança as recorrências de qualquer pessoa
@DirtiesContext
@Tag("concorrencia")
@ExtendWith(OutputCaptureExtension.class)
class GeracaoDeRecorrenciasIT {

    private static final int TRAVA_DO_TESTE = 880_056;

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
    GenerateDueTransactions geracao;

    @Autowired
    GeracaoDeRecorrencias job;

    @Autowired
    CreateRecurrence criacao;

    @Autowired
    UpdateRecurrence edicao;

    @Autowired
    DeleteRecurrence exclusao;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private record Sessao(UUID usuario, String email, String access, UUID conta) {
    }

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(banco);
    }

    /** O que sobrou de outro caso não entra na rodada deste. */
    @BeforeEach
    void limpar() {
        jdbc().update("update recurrences set deleted_at = now()");
    }

    private HttpResponse<String> pedir(String metodo, String rota, String corpo, String access) throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .method(metodo, HttpRequest.BodyPublishers.ofString(corpo))
                .header("Content-Type", "application/json");
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static UUID idDe(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return UUID.fromString(r.body().split("\"id\":\"")[1].split("\"")[0]);
    }

    private String token(String email) throws Exception {
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null)
                .body().split("\"accessToken\":\"")[1].split("\"")[0];
    }

    private UUID conta(String access) throws Exception {
        return idDe(pedir("POST", "/api/v1/accounts", "{\"type\":\"CHECKING\",\"name\":\"Teste\","
                + "\"openingBalance\":{\"amount\":\"100.00\",\"currency\":\"BRL\"}}", access));
    }

    /** Pessoa nova com uma conta em reais de 100,00. */
    private Sessao entrar() throws Exception {
        String email = Cadastros.emailUnico();
        UUID usuario = idDe(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null));
        String access = token(email);
        return new Sessao(usuario, email, access, conta(access));
    }

    private LocalDate hoje() {
        return LocalDate.ofInstant(relogio.instant(), ZoneId.of("America/Sao_Paulo"));
    }

    private void passar(int dias) {
        relogio.avancar(Duration.ofDays(dias));
    }

    private UUID semanal(Sessao s, LocalDate primeira, UUID categoria) {
        return criacao.create(new CreateRecurrence.Command(s.usuario(), s.conta(), Money.of("30.00", "BRL"),
                Direction.DEBIT, "test-descricao-reservada", null, categoria, Frequency.WEEKLY, primeira, null,
                null)).id();
    }

    private UpdateRecurrence.Command mudanca(Sessao s, UUID id, long versao, UUID conta, String valor) {
        return new UpdateRecurrence.Command(s.usuario(), id, versao, conta,
                valor == null ? null : Money.of(valor, "BRL"), null, null, null, null, null, null, Set.of(), null);
    }

    private List<Map<String, Object>> ocorrencias(UUID recorrencia) {
        return jdbc().queryForList("select id, occurrence_date::text as dia, amount::text as valor, status, "
                + "origin, category_id, category_source, deleted_at from transactions where recurrence_id = ? "
                + "order by occurrence_date", recorrencia);
    }

    private Object coluna(String coluna, UUID recorrencia) {
        return jdbc().queryForObject("select " + coluna + " from recurrences where id = ?", Object.class, recorrencia);
    }

    private String saldo(UUID conta) {
        return jdbc().queryForObject("select balance::text from accounts where id = ?", String.class, conta);
    }

    private void exigirInvariante(UUID conta) {
        assertThat(jdbc().queryForObject("select a.balance - a.opening_balance - coalesce((select sum(case "
                + "t.direction when 'CREDIT' then t.amount else -t.amount end) from transactions t where "
                + "t.account_id = a.id and t.deleted_at is null and t.status = 'POSTED'), 0) from accounts a "
                + "where a.id = ?", BigDecimal.class, conta)).isEqualByComparingTo("0");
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

    /** O resultado, ou o nome da recusa: as portas lançam o que o HTTP traduz. */
    private static Callable<Object> com(Callable<Object> acao) {
        return () -> {
            try {
                return acao.call();
            } catch (ConflitoException e) {
                return "conflito";
            } catch (CampoInvalidoException e) {
                return "campo " + e.campo();
            }
        };
    }

    private Callable<Object> rodada() {
        return () -> geracao.generateDue();
    }

    private Callable<Object> http(String metodo, String rota, Sessao s) {
        return () -> pedir(metodo, rota, "", s.access()).statusCode();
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
                Future<Object> a = pool.submit(com(primeiro));
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                Future<Object> b = pool.submit(com(segundo));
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

    // ---- o job -----------------------------------------------------------------------------------------------------

    @Test
    void deve_lancar_as_perdidas_pelo_job_cada_uma_no_seu_dia() throws Exception {
        // prova: depois de uma parada, contra o banco · mata: job sem ligação; próxima não gravada; ocorrência sem a
        // data; saldo por fora; sem ShedLock
        Sessao s = entrar();
        LocalDate primeira = hoje();
        UUID r = semanal(s, primeira, null);
        passar(15);

        job.gerar();

        assertThat(ocorrencias(r)).extracting(o -> o.get("dia")).containsExactly(primeira.toString(),
                primeira.plusDays(7).toString(), primeira.plusDays(14).toString());
        assertThat(ocorrencias(r)).extracting(o -> o.get("status")).containsOnly("POSTED");
        assertThat(ocorrencias(r)).extracting(o -> o.get("origin")).containsOnly("MANUAL");
        assertThat(saldo(s.conta())).isEqualTo("10.0000");
        assertThat(coluna("next_occurrence::text", r)).isEqualTo(primeira.plusDays(21).toString());
        assertThat(jdbc().queryForObject("select count(*) from audit_log a join transactions t on a.entity_id = t.id "
                + "where t.recurrence_id = ? and a.action = 'TRANSACTION_CREATED' and a.actor_user_id is null",
                Integer.class, r)).isEqualTo(3);
        assertThat(jdbc().queryForObject("select count(*) from shedlock where name = 'geracao-de-recorrencias'",
                Integer.class)).isEqualTo(1);
        exigirInvariante(s.conta());
    }

    @Test
    void nao_deve_recriar_a_ocorrencia_que_a_pessoa_apagou() throws Exception {
        // prova: o que foi apagado não volta · mata: decidir pelo que há vivo em transactions
        Sessao s = entrar();
        UUID r = semanal(s, hoje(), null);
        geracao.generateDue();
        Object id = ocorrencias(r).get(0).get("id");
        Sessao agora = new Sessao(s.usuario(), s.email(), token(s.email()), s.conta());
        assertThat(pedir("DELETE", "/api/v1/transactions/" + id, "", agora.access()).statusCode()).isEqualTo(204);

        assertThat(geracao.generateDue()).isZero();

        assertThat(ocorrencias(r)).hasSize(1);
        assertThat(saldo(s.conta())).isEqualTo("100.0000");
    }

    @Test
    void deve_criar_uma_so_quando_duas_rodadas_correm_juntas() throws Exception {
        // prova: dois jobs, sem depender do ShedLock · mata: sem a versão no avanço e sem o índice único; lançamento que
        // sobrevive à disputa perdida
        Sessao s = entrar();
        UUID r = semanal(s, hoje(), null);

        List<Object> resultado = emFila("accounts", rodada(), rodada());

        assertThat(resultado).containsExactly(1, 0);
        assertThat(ocorrencias(r)).hasSize(1);
        assertThat(saldo(s.conta())).isEqualTo("70.0000");
        exigirInvariante(s.conta());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_ordenar_a_edicao_e_o_job(boolean jobPrimeiro) throws Exception {
        // prova: PATCH contra o job nas duas ordens · mata: deadlock; versão parada no job; lançar com o valor velho
        // depois do 200 da edição
        Sessao s = entrar();
        UUID r = semanal(s, hoje(), null);
        Callable<Object> editar = () -> edicao.update(mudanca(s, r, 0, null, "50.00")).version();

        List<Object> resultado = jobPrimeiro ? emFila("accounts", rodada(), editar)
                : emFila("recurrences", editar, rodada());

        if (jobPrimeiro) {
            assertThat(resultado).containsExactly(1, "conflito");
        } else {
            assertThat(resultado.get(0)).isEqualTo(1L);
        }
        geracao.generateDue();
        assertThat(ocorrencias(r)).extracting(o -> o.get("valor"))
                .containsExactly(jobPrimeiro ? "30.0000" : "50.0000");
        exigirInvariante(s.conta());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_ordenar_a_exclusao_e_o_job(boolean jobPrimeiro) throws Exception {
        // prova: DELETE contra o job nas duas ordens · mata: lançar depois de excluída; exclusão perdida pelo avanço
        Sessao s = entrar();
        UUID r = semanal(s, hoje(), null);
        Callable<Object> excluir = () -> {
            exclusao.delete(s.usuario(), r, null);
            return "excluida";
        };

        List<Object> resultado = jobPrimeiro ? emFila("accounts", rodada(), excluir)
                : emFila("recurrences", excluir, rodada());

        assertThat(resultado).containsExactlyElementsOf(jobPrimeiro ? List.of(1, "excluida") : List.of("excluida", 0));
        assertThat(coluna("deleted_at", r)).isNotNull();
        assertThat(ocorrencias(r)).hasSize(jobPrimeiro ? 1 : 0);
        exigirInvariante(s.conta());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_lancar_sem_categoria_quando_ela_e_excluida_no_meio(boolean jobPrimeiro, CapturedOutput saida)
            throws Exception {
        // prova: job contra a exclusão de categoria, nas duas ordens, sem WARN · mata: deadlock (linha antes da
        // categoria), que sem olhar o log passa quando a vítima é o job; recorrência que segue apontando a excluída
        // e falha para sempre
        Sessao s = entrar();
        UUID categoria = idDe(pedir("POST", "/api/v1/categories",
                "{\"name\":\"Teste " + UUID.randomUUID() + "\",\"kind\":\"EXPENSE\"}", s.access()));
        UUID r = semanal(s, hoje(), categoria);
        Callable<Object> excluir = http("DELETE", "/api/v1/categories/" + categoria, s);

        List<Object> resultado = jobPrimeiro ? emFila("accounts", rodada(), excluir)
                : emFila("categories", excluir, rodada());
        geracao.generateDue();

        assertThat(resultado).contains(204);
        assertThat(saida.getAll()).doesNotContain("Falha ao lancar a recorrencia " + r);
        assertThat(ocorrencias(r)).singleElement()
                .satisfies(o -> assertThat(o.get("category_id")).isNull());
        assertThat(coluna("category_id", r)).isNull();
        exigirInvariante(s.conta());
    }

    @Test
    void deve_responder_404_a_edicao_que_perde_para_a_exclusao() throws Exception {
        // prova: a linha que sumiu entre a leitura e a escrita é 404 · mata: 409 para toda escrita sem linha; edição
        // que grava na excluída
        Sessao s = entrar();
        UUID r = semanal(s, hoje().plusDays(3), null);
        Callable<Object> excluir = () -> {
            exclusao.delete(s.usuario(), r, null);
            return "excluida";
        };
        Callable<Object> editar = () -> {
            try {
                return edicao.update(mudanca(s, r, 0, null, "50.00")).version();
            } catch (RecursoNaoEncontradoException e) {
                return "inexistente";
            }
        };

        assertThat(emFila("recurrences", excluir, editar)).containsExactly("excluida", "inexistente");
        assertThat(coluna("amount::text", r)).isEqualTo("30.0000");
    }

    @Test
    void deve_alcancar_as_que_passam_do_primeiro_lote() throws Exception {
        // prova: a segunda página da lista contra o banco · mata: posição aplicada ao contrário; ordem por id perdida
        Sessao s = entrar();
        UUID modelo = semanal(s, hoje(), null);
        jdbc().update("insert into recurrences (id, user_id, account_id, amount, currency, direction, description, "
                + "rrule, next_occurrence, created_at, updated_at, version) select gen_random_uuid(), user_id, "
                + "account_id, amount, currency, direction, description, rrule, next_occurrence, created_at, "
                + "updated_at, 0 from recurrences, generate_series(1, 100) where id = ?", modelo);

        assertThat(geracao.generateDue()).isEqualTo(101);
        exigirInvariante(s.conta());
    }

    @Test
    void deve_soltar_a_categoria_excluida_subindo_a_versao_e_voltar_ao_motor() throws Exception {
        // prova: D9 na recorrência · mata: chave estrangeira apontando a excluída; versão parada; motor não consultado
        Sessao s = entrar();
        UUID categoria = idDe(pedir("POST", "/api/v1/categories",
                "{\"name\":\"Teste " + UUID.randomUUID() + "\",\"kind\":\"EXPENSE\"}", s.access()));
        UUID r = semanal(s, hoje(), categoria);
        idDe(pedir("POST", "/api/v1/category-rules", "{\"matchField\":\"DESCRIPTION\",\"matchType\":\"CONTAINS\","
                + "\"pattern\":\"descricao-reservada\",\"categoryId\":\"01940000-0000-7000-8000-000000000002\"}",
                s.access()));

        assertThat(pedir("DELETE", "/api/v1/categories/" + categoria, "", s.access()).statusCode()).isEqualTo(204);

        assertThat(coluna("category_id", r)).isNull();
        assertThat(coluna("version", r)).isEqualTo(1L);
        geracao.generateDue();
        assertThat(ocorrencias(r)).singleElement().satisfies(o -> {
            assertThat(o.get("category_id")).hasToString("01940000-0000-7000-8000-000000000002");
            assertThat(o.get("category_source")).isEqualTo("RULE");
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nao_deve_apontar_para_a_conta_que_esta_sendo_excluida(boolean edicaoDeConta) throws Exception {
        // prova: criar e trocar de conta esperam a trava dela · mata: POST ou PATCH sem travar a conta
        Sessao s = entrar();
        UUID nova = conta(s.access());
        UUID r = edicaoDeConta ? semanal(s, hoje().plusDays(3), null) : null;
        Callable<Object> usar = edicaoDeConta
                ? () -> edicao.update(mudanca(s, r, 0, nova, null)).version()
                : () -> semanal(new Sessao(s.usuario(), s.email(), s.access(), nova), hoje(), null);

        List<Object> resultado = emFila("accounts", http("DELETE", "/api/v1/accounts/" + nova, s), usar);

        assertThat(resultado).containsExactly(204, "campo accountId");
        assertThat(jdbc().queryForObject("select count(*) from recurrences where account_id = ? "
                + "and deleted_at is null", Integer.class, nova)).isZero();
    }

    @Test
    void deve_contar_como_uso_da_conta_tambem_a_encerrada() throws Exception {
        // prova: viva é a não excluída · mata: olhar só a que ainda tem data
        Sessao s = entrar();
        LocalDate primeira = hoje();
        criacao.create(new CreateRecurrence.Command(s.usuario(), s.conta(), Money.of("1.00", "BRL"), Direction.DEBIT,
                "test-fim", null, null, Frequency.WEEKLY, primeira.plusDays(1), primeira.plusDays(1), null));
        passar(9);
        geracao.generateDue();
        Sessao agora = new Sessao(s.usuario(), s.email(), token(s.email()), s.conta());
        UUID transacao = jdbc().queryForObject("select id from transactions where account_id = ?", UUID.class,
                s.conta());
        assertThat(pedir("DELETE", "/api/v1/transactions/" + transacao, "", agora.access()).statusCode())
                .isEqualTo(204);

        assertThat(pedir("DELETE", "/api/v1/accounts/" + s.conta(), "", agora.access()).statusCode()).isEqualTo(409);
    }

    @ParameterizedTest
    @ValueSource(strings = {"recurrences", "transactions", "audit_log"})
    void deve_lancar_as_outras_quando_uma_falha_no_banco_e_ela_na_rodada_seguinte(String onde) throws Exception {
        // prova: próxima data, lançamento, saldo e trilha são uma transação por item · mata: próxima avançada fora;
        // uma transação para a rodada; a primeira falha interrompe
        Sessao ruim = entrar();
        Sessao boa = entrar();
        LocalDate primeira = hoje();
        UUID a = semanal(ruim, primeira, null);
        UUID b = semanal(boa, primeira, null);
        String condicao = switch (onde) {
            case "recurrences" -> "new.id = '" + a + "'";
            case "transactions" -> "new.recurrence_id = '" + a + "'";
            default -> "new.action = 'TRANSACTION_CREATED'";
        };
        // na trilha, só o lançamento da recorrência que deve falhar
        String corpo = onde.equals("audit_log")
                ? "if exists (select 1 from transactions where id = new.entity_id and recurrence_id = '" + a
                        + "') then raise exception 'falha de teste'; end if; return new;"
                : "raise exception 'falha de teste';";
        try (Connection c = banco.getConnection()) {
            sql(c, "create or replace function test_falha() returns trigger language plpgsql as $f$ begin " + corpo
                    + " end $f$");
            String evento = onde.equals("recurrences") ? "update" : "insert";
            sql(c, "create or replace trigger test_falha before " + evento + " on " + onde + " for each row when ("
                    + condicao + ") execute function test_falha()");
            try {
                assertThat(geracao.generateDue()).isEqualTo(1);
            } finally {
                sql(c, "drop trigger test_falha on " + onde);
            }
        }
        assertThat(ocorrencias(a)).isEmpty();
        assertThat(coluna("next_occurrence::text", a)).isEqualTo(primeira.toString());
        assertThat(saldo(ruim.conta())).isEqualTo("100.0000");
        assertThat(ocorrencias(b)).hasSize(1);

        assertThat(geracao.generateDue()).isEqualTo(1);

        assertThat(ocorrencias(a)).hasSize(1);
        exigirInvariante(ruim.conta());
    }

    @Test
    void nao_deve_lancar_de_conta_de_usuario_em_exclusao() throws Exception {
        // prova: PENDING_DELETION fica como está · mata: job sem olhar o usuário
        Sessao s = entrar();
        UUID r = semanal(s, hoje(), null);
        jdbc().update("update users set status = 'PENDING_DELETION', deleted_at = now() where id = ?", s.usuario());

        job.gerar();

        assertThat(ocorrencias(r)).isEmpty();
        assertThat(coluna("version", r)).isEqualTo(0L);
    }
}
