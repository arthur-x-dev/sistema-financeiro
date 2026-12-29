package com.fintrack.users;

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
import java.util.List;
import java.util.Map;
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
 * M-0015, B9: a exclusão contra o login e a renovação em curso. Cada caso prende o primeiro pedido antes do commit, por um
 * gatilho de teste num banco próprio, e só então dispara o segundo.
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
class ExclusaoConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_015;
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

    private HttpResponse<String> login(String email) throws Exception {
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null);
    }

    private HttpResponse<String> excluir(Conta conta) throws Exception {
        return pedir("DELETE", "/api/v1/users/me",
                Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)), conta.access(), null);
    }

    private HttpResponse<String> renovar(String refresh) throws Exception {
        return pedir("POST", "/api/v1/auth/refresh", null, null, refresh);
    }

    private static String refreshDe(HttpResponse<String> r) {
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private Conta conta() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        HttpResponse<String> r = login(email);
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

    @Test
    void deve_derrubar_a_sessao_do_login_que_estava_no_meio_quando_a_exclusao_chegou() throws Exception {
        // prova: conta excluída sem sessão viva · mata: encerrar as sessões antes de marcar a conta
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_SESSAO, () -> login(conta.email()),
                () -> excluir(conta));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(202);
        assertThat(vivas(conta.email())).isZero();
        assertThat(renovar(refreshDe(r.get(0))).statusCode()).isEqualTo(401);
    }

    @Test
    void deve_recusar_o_login_quando_a_exclusao_ainda_nao_confirmou() throws Exception {
        // prova: o login espera a marca e relê a conta · mata: marcar sem travar a linha que o login confere
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_USUARIO, () -> excluir(conta),
                () -> login(conta.email()));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(202);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(401);
        assertThat(vivas(conta.email())).isZero();
    }

    @Test
    void deve_derrubar_o_sucessor_da_renovacao_que_estava_no_meio_quando_a_exclusao_chegou() throws Exception {
        // prova: a raiz é travada antes de revogar (M-0008) · mata: um UPDATE sozinho, que não vê o sucessor
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_SESSAO, () -> renovar(conta.refresh()),
                () -> excluir(conta));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(202);
        assertThat(vivas(conta.email())).isZero();
    }
}
