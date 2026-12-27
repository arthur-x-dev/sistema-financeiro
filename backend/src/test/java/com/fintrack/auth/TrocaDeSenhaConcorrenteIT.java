package com.fintrack.auth;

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
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
 * M-0012, B9: a troca de senha contra outra troca, a redefinição e o login em curso. Cada caso prende o primeiro pedido
 * antes do commit, por um gatilho de teste num banco próprio, e só então dispara o segundo.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
@Tag("seguranca")
class TrocaDeSenhaConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_013;
    private static final String SENHA_A = "test-senha-nova-a-de-teste-1";
    private static final String SENHA_B = "test-senha-nova-b-de-teste-2";
    private static final String ANTES_DE_GRAVAR_USUARIO = "before update on users for each row";
    private static final String ANTES_DE_GRAVAR_SESSAO = "before insert on refresh_tokens for each row";

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private record Conta(String email, String access, String refresh) {
    }

    private HttpResponse<String> pedir(String metodo, String rota, String corpo, String access, String refresh)
            throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        if (refresh != null) {
            pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> login(String email, String senha) throws Exception {
        return pedir("POST", "/api/v1/auth/login", Cadastros.json(Map.of("email", email, "password", senha)), null,
                null);
    }

    private HttpResponse<String> trocar(Conta conta, String nova) throws Exception {
        return pedir("PUT", "/api/v1/users/me/password",
                Cadastros.json(Map.of("currentPassword", Cadastros.SENHA, "newPassword", nova)), conta.access(), null);
    }

    private static String refreshDe(HttpResponse<String> r) {
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private Conta conta() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        HttpResponse<String> r = login(email, Cadastros.SENHA);
        return new Conta(email, r.body().split("\"accessToken\":\"")[1].split("\"")[0], refreshDe(r));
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

    /** Dispara {@code primeiro}, preso no gatilho; depois {@code segundo}, até ele também travar; e solta os dois. */
    private List<HttpResponse<String>> juntos(String gatilho, Callable<HttpResponse<String>> primeiro,
            Callable<HttpResponse<String>> segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            String tabela = gatilho.contains(" on users ") ? "users" : "refresh_tokens";
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura " + gatilho + " execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(primeiro);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                assertThat(a.isDone()).as("o primeiro para no gatilho").isFalse();
                Future<HttpResponse<String>> b = pool.submit(segundo);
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

    private int vivas(String email) {
        return new JdbcTemplate(banco).queryForObject("select count(*) from refresh_tokens t join users u "
                + "on u.id = t.user_id where u.email = ?::citext and t.revoked_at is null", Integer.class, email);
    }

    private int renovar(String refresh) throws Exception {
        return pedir("POST", "/api/v1/auth/refresh", null, null, refresh).statusCode();
    }

    @Test
    void deve_aceitar_uma_so_quando_duas_trocas_chegam_juntas_com_a_mesma_senha_atual() throws Exception {
        // prova: a segunda perde sem deadlock · mata: trocar sem a condição do carimbo (as duas 200); stillValid com FOR
        // SHARE e depois UPDATE (deadlock, 500)
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_USUARIO, () -> trocar(conta, SENHA_A),
                () -> trocar(conta, SENHA_B));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(400);
        assertThat(r.get(1).body()).contains("currentPassword");
        assertThat(login(conta.email(), SENHA_B).statusCode()).isEqualTo(401);
        assertThat(vivas(conta.email())).isEqualTo(1);
        assertThat(renovar(refreshDe(r.get(0)))).isEqualTo(200);
    }

    @Test
    void deve_recusar_o_link_sem_deadlock_quando_a_redefinicao_chega_durante_a_troca() throws Exception {
        // prova: link pendente morre com a troca e as travas têm a mesma ordem · mata: gravar o usuário antes de
        // invalidar o link (deadlock: um dos dois dá 500)
        Conta conta = conta();
        String token = "test-link-" + UUID.randomUUID();
        new JdbcTemplate(banco).update("insert into password_reset_tokens (id, user_id, token_hash, expires_at, "
                + "used_at) select ?, id, sha256(?), '2030-01-01T00:00:00Z', null from users where email = ?::citext",
                UUID.randomUUID(), token.getBytes(StandardCharsets.UTF_8), conta.email());

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_USUARIO, () -> trocar(conta, SENHA_A),
                () -> pedir("POST", "/api/v1/auth/password/reset",
                        Cadastros.json(Map.of("token", token, "password", SENHA_B)), null, null));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(400);
        assertThat(login(conta.email(), SENHA_A).statusCode()).isEqualTo(200);
        assertThat(login(conta.email(), SENHA_B).statusCode()).isEqualTo(401);
    }

    @Test
    void deve_derrubar_a_sessao_do_login_que_estava_no_meio_quando_a_troca_chegou() throws Exception {
        // prova: senha trocada com sessão velha viva não acontece · mata: encerrar as sessões antes de trocar a senha;
        // stillValid sem trava
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_SESSAO, () -> login(conta.email(), Cadastros.SENHA),
                () -> trocar(conta, SENHA_A));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(200);
        assertThat(renovar(refreshDe(r.get(0)))).isEqualTo(401);
        assertThat(vivas(conta.email())).isEqualTo(1);
        assertThat(renovar(refreshDe(r.get(1)))).isEqualTo(200);
    }

    @Test
    void deve_recusar_o_login_com_a_senha_antiga_quando_a_troca_ainda_nao_confirmou() throws Exception {
        // prova: a proteção da M-0011 com o carimbo · mata: stillValid que não espera a troca ou não relê a linha
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_USUARIO, () -> trocar(conta, SENHA_A),
                () -> login(conta.email(), Cadastros.SENHA));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(401);
        assertThat(vivas(conta.email())).isEqualTo(1);
    }
}
