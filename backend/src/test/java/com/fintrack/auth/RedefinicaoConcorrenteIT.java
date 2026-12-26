package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.CaixaDeEmail;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * M-0011: as corridas da redefinição, resolvidas no banco. Como no {@code RefreshConcorrenteIT}, um gatilho de teste num
 * banco próprio segura uma transação antes do commit, com um advisory lock que o teste detém, e o segundo pedido tem de
 * parar no BANCO (ou terminar) antes de ela ser solta.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): o contexto tem banco próprio e não serve a mais ninguém; em cache, o pool dele soma ao
// dos outros e o Postgres singleton recusa conexão («too many clients») às classes seguintes
@DirtiesContext
@Tag("concorrencia")
@Tag("seguranca")
class RedefinicaoConcorrenteIT {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String REDEFINIR = "/api/v1/auth/password/reset";
    private static final String NOVA = "test-senha-nova-de-teste-123";
    private static final int TRAVA_DO_TESTE = 880_011;

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    PasswordResetTokenStore tokens;

    @Autowired
    PlatformTransactionManager transacoes;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private record Conta(UUID id, String email) {
    }

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(banco);
    }

    private HttpResponse<String> postar(String rota, Map<String, Object> corpo, String refresh) throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .POST(corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(Cadastros.json(corpo)));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        if (refresh != null) {
            pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String refreshDe(HttpResponse<String> r) {
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private Conta cadastrar() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(postar(Cadastros.ROTA, Cadastros.corpo(email), null).statusCode()).isEqualTo(201);
        return new Conta(jdbc().queryForObject("select id from users where email = cast(? as citext)", UUID.class,
                email), email);
    }

    private HttpResponse<String> login(String email, String senha) throws Exception {
        return postar(LOGIN, Map.of("email", email, "password", senha), null);
    }

    private String sessao(String email) throws Exception {
        HttpResponse<String> r = login(email, Cadastros.SENHA);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return refreshDe(r);
    }

    private String pedirToken(String email) throws Exception {
        assertThat(postar("/api/v1/auth/password/forgot", Map.of("email", email), null).statusCode()).isEqualTo(202);
        return CaixaDeEmail.aguardar(email, 1).get(0).token();
    }

    private HttpResponse<String> redefinir(String token, String senha) throws Exception {
        return postar(REDEFINIR, Map.of("token", token, "password", senha), null);
    }

    private int vivas(UUID usuario) {
        return jdbc().queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, usuario);
    }

    private int esperandoTrava() {
        return jdbc().queryForObject("select count(*) from pg_stat_activity where datname = current_database() "
                + "and wait_event_type = 'Lock'", Integer.class);
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private interface Pedido {
        HttpResponse<String> enviar() throws Exception;
    }

    /**
     * Manda o primeiro pedido e espera ele parar no gatilho (transação aberta); manda os demais, um a um, e espera cada
     * um parar no banco (ou terminar); então solta. Devolve as respostas na ordem dos pedidos.
     */
    private List<HttpResponse<String>> sobrepostos(String tabela, String evento, String condicao, Pedido primeiro,
            Pedido... demais) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1 + demais.length);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura before " + evento + " on " + tabela
                    + " for each row when (" + condicao + ") execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                List<Future<HttpResponse<String>>> futuros = new ArrayList<>();
                futuros.add(pool.submit(primeiro::enviar));
                Awaits.PADRAO.until(() -> futuros.get(0).isDone() || esperandoTrava() >= 1);
                assertThat(futuros.get(0).isDone()).as("o primeiro para no gatilho, sem commit").isFalse();
                for (Pedido p : demais) {
                    Future<HttpResponse<String>> f = pool.submit(p::enviar);
                    futuros.add(f);
                    int esperados = futuros.size();
                    Awaits.PADRAO.until(() -> f.isDone() || esperandoTrava() >= esperados);
                }
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                List<HttpResponse<String>> respostas = new ArrayList<>();
                for (Future<HttpResponse<String>> f : futuros) {
                    respostas.add(f.get(30, TimeUnit.SECONDS));
                }
                return respostas;
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura on " + tabela);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deve_trocar_a_senha_uma_so_vez_quando_10_redefinicoes_usam_o_mesmo_token() throws Exception {
        // prova: o consumo é um UPDATE condicional · mata: SELECT e depois UPDATE; 500 por corrida
        Conta conta = cadastrar();
        String token = pedirToken(conta.email());
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch largada = new CountDownLatch(1);
        List<Integer> status = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futuros = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                String senha = "test-senha-concorrente-" + i;
                futuros.add(pool.submit(() -> {
                    largada.await();
                    return redefinir(token, senha);
                }));
            }
            largada.countDown();
            for (Future<HttpResponse<String>> f : futuros) {
                status.add(f.get(60, TimeUnit.SECONDS).statusCode());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(status).containsOnly(204, 400);
        assertThat(status.stream().filter(s -> s == 204)).hasSize(1);
        int vencedor = status.indexOf(204);
        assertThat(login(conta.email(), "test-senha-concorrente-" + vencedor).statusCode()).isEqualTo(200);
        assertThat(login(conta.email(), "test-senha-concorrente-" + (vencedor + 1) % 10).statusCode()).isEqualTo(401);
    }

    @Test
    void deve_revogar_tambem_o_sucessor_em_voo_quando_a_redefinicao_chega_durante_uma_rotacao() throws Exception {
        // prova: a raiz é travada antes do UPDATE · mata: UPDATE sem a trava (o sucessor sem commit sobrevive); SELECT
        // ... FOR UPDATE na linha de users (deadlock com a FK do sucessor: 500)
        Conta conta = cadastrar();
        String refresh = sessao(conta.email());
        String token = pedirToken(conta.email());

        List<HttpResponse<String>> r = sobrepostos("refresh_tokens", "insert", "new.parent_id is not null",
                () -> postar(REFRESH, null, refresh), () -> redefinir(token, NOVA));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(204);
        assertThat(vivas(conta.id())).isZero();
        assertThat(postar(REFRESH, null, refreshDe(r.get(0))).statusCode()).isEqualTo(401);
    }

    @Test
    void deve_encerrar_a_sessao_do_login_em_voo_quando_a_redefinicao_chega_antes_do_commit_dele() throws Exception {
        // prova: o login segura a linha do usuário até o commit, e a redefinição muda a senha ANTES de revogar · mata:
        // stillValid sem trava; revogar antes de trocar a senha (a sessão nova escapa)
        Conta conta = cadastrar();
        String token = pedirToken(conta.email());

        List<HttpResponse<String>> r = sobrepostos("refresh_tokens", "insert", "new.parent_id is null",
                () -> login(conta.email(), Cadastros.SENHA), () -> redefinir(token, NOVA));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(204);
        assertThat(vivas(conta.id())).isZero();
        assertThat(postar(REFRESH, null, refreshDe(r.get(0))).statusCode()).isEqualTo(401);
    }

    @Test
    void deve_recusar_o_login_com_a_senha_antiga_e_o_refresh_quando_eles_chegam_antes_do_commit_da_redefinicao()
            throws Exception {
        // prova: a senha conferida contra o hash antigo não abre sessão · mata: inserir a família sem reconferir a
        // credencial sob trava
        Conta conta = cadastrar();
        String refresh = sessao(conta.email());
        String token = pedirToken(conta.email());

        List<HttpResponse<String>> r = sobrepostos("audit_log", "insert", "new.action = 'PASSWORD_RESET'",
                () -> redefinir(token, NOVA), () -> login(conta.email(), Cadastros.SENHA),
                () -> postar(REFRESH, null, refresh));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(204);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(401);
        assertThat(r.get(2).statusCode()).as(r.get(2).body()).isEqualTo(401);
        assertThat(vivas(conta.id())).isZero();
    }

    @Test
    void deve_deixar_um_so_token_vivo_sem_erro_quando_10_emissoes_do_mesmo_usuario_chegam_juntas() throws Exception {
        // prova: a emissão é serializada por usuário · mata: invalidar e inserir sem trava (o índice único estoura, ou
        // ficam dois links vivos)
        Conta conta = cadastrar();
        TransactionTemplate transacao = new TransactionTemplate(transacoes);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<?>> futuros = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                futuros.add(pool.submit(() -> {
                    largada.await();
                    Instant agora = Instant.parse("2026-01-15T12:00:00Z");
                    byte[] hash = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
                    transacao.executeWithoutResult(s -> tokens.substituir(new NovoTokenDeReset(UUID.randomUUID(),
                            conta.id(), hash, agora, agora.plus(Duration.ofMinutes(30)))));
                    return null;
                }));
            }
            largada.countDown();
            for (Future<?> f : futuros) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc().queryForObject("select count(*) from password_reset_tokens where user_id = ?",
                Integer.class, conta.id())).isEqualTo(10);
        assertThat(jdbc().queryForObject("select count(*) from password_reset_tokens where user_id = ? "
                + "and used_at is null", Integer.class, conta.id())).isEqualTo(1);
    }
}
