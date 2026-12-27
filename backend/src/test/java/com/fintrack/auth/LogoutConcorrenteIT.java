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
import java.util.Map;
import java.util.UUID;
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
 * M-0009, B9: o logout que chega no meio de uma rotação. A rotação fica aberta, antes do commit, por um gatilho de teste
 * que espera um advisory lock que o teste detém, num banco próprio (o mesmo arranjo do {@code RefreshConcorrenteIT}).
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
class LogoutConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_009;

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private HttpResponse<String> postar(String rota, String corpo, String refresh, String access) throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .POST(corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        if (refresh != null) {
            pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String refreshDe(HttpResponse<String> r) {
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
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

    @Test
    void deve_revogar_tambem_o_sucessor_em_voo_quando_o_logout_chega_durante_a_rotacao() throws Exception {
        // prova: o logout espera a rotação e derruba a família inteira · mata: UPDATE por family_id sem travar a raiz (o
        // sucessor sem commit sobrevive e a sessão segue viva depois do «saiu»)
        String email = Cadastros.emailUnico();
        assertThat(postar(Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        HttpResponse<String> login = postar("/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null);
        String refresh = refreshDe(login);
        String access = login.body().split("\"accessToken\":\"")[1].split("\"")[0];

        HttpResponse<String> rotacao;
        HttpResponse<String> saida;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_sucessor() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_sucessor before insert on refresh_tokens for each row "
                    + "when (new.parent_id is not null) execute function test_segura_sucessor()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(() -> postar("/api/v1/auth/refresh", null, refresh, null));
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                assertThat(a.isDone()).as("o refresh para no gatilho").isFalse();
                Future<HttpResponse<String>> b = pool.submit(() -> postar("/api/v1/auth/logout", null, refresh, access));
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                rotacao = a.get(30, TimeUnit.SECONDS);
                saida = b.get(30, TimeUnit.SECONDS);
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura_sucessor on refresh_tokens");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(rotacao.statusCode()).as(rotacao.body()).isEqualTo(200);
        assertThat(saida.statusCode()).as(saida.body()).isEqualTo(204);
        UUID familia = new JdbcTemplate(banco).queryForObject(
                "select family_id from refresh_tokens where token_hash = sha256(?)", UUID.class,
                (Object) refresh.getBytes(StandardCharsets.UTF_8));
        assertThat(new JdbcTemplate(banco).queryForObject(
                "select count(*) from refresh_tokens where family_id = ? and revoked_at is null", Integer.class,
                familia)).isZero();
        assertThat(postar("/api/v1/auth/refresh", null, refreshDe(rotacao), null).statusCode()).isEqualTo(401);
    }
}
