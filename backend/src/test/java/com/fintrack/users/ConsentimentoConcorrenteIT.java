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
 * M-0013, B9: dois pedidos sobre o mesmo consentimento. O primeiro fica preso antes do commit, por um gatilho de teste num
 * banco próprio (o arranjo do {@code PerfilConcorrenteIT}); o segundo chega com ele preso.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.signup.mode=OPEN", Cadastros.PROPRIEDADE_VERSAO_DA_POLITICA})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
@Tag("lgpd")
class ConsentimentoConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_013;
    private static final String ROTA = "/api/v1/users/me/consents";
    private static final String CONCESSAO = "{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\""
            + Cadastros.VERSAO_DA_POLITICA + "\"}";

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private record Sessao(UUID usuario, String access) {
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

    private Sessao entrar() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null).statusCode())
                .isEqualTo(201);
        String access = pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null)
                .body().split("\"accessToken\":\"")[1].split("\"")[0];
        UUID id = new JdbcTemplate(banco).queryForObject("select id from users where email = ?::citext", UUID.class,
                email);
        return new Sessao(id, access);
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

    private interface Pedido {
        HttpResponse<String> enviar() throws Exception;
    }

    /** O primeiro para no gatilho de {@code operacao} em {@code consents}; o segundo chega com ele parado. */
    private List<HttpResponse<String>> emCorrida(String operacao, Pedido primeiro, Pedido segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_consentimento() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_consentimento before " + operacao
                    + " on consents for each row execute function test_segura_consentimento()");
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
                sql(trava, "drop trigger test_segura_consentimento on consents");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static String vistos(List<HttpResponse<String>> r) {
        return r.get(0).body() + " | " + r.get(1).body();
    }

    private int total(Sessao s, String condicao) {
        return new JdbcTemplate(banco).queryForObject("select count(*) from consents where user_id = ? "
                + "and purpose = 'BANK_SHARING' and " + condicao, Integer.class, s.usuario());
    }

    private int auditadas(Sessao s, String acao) {
        return new JdbcTemplate(banco).queryForObject(
                "select count(*) from audit_log where actor_user_id = ? and action = ?", Integer.class, s.usuario(),
                acao);
    }

    @Test
    void deve_criar_uma_linha_so_quando_dois_post_chegam_juntos() throws Exception {
        // prova: idempotência sob corrida · mata: sem a trava (o índice devolve 500 ao segundo); sem o índice e sem a
        // trava (duas linhas)
        Sessao s = entrar();

        var r = emCorrida("insert", () -> pedir("POST", ROTA, CONCESSAO, s.access()),
                () -> pedir("POST", ROTA, CONCESSAO, s.access()));

        assertThat(r).extracting(HttpResponse::statusCode).as(vistos(r)).containsExactly(201, 200);
        assertThat(total(s, "true")).isEqualTo(1);
        assertThat(auditadas(s, "CONSENT_GRANTED")).isEqualTo(1);
    }

    @Test
    void deve_revogar_uma_vez_so_quando_dois_delete_chegam_juntos() throws Exception {
        // prova: uma revogação, uma linha de trilha · mata: os dois lerem o vigente antes de um gravar
        Sessao s = entrar();
        assertThat(pedir("POST", ROTA, CONCESSAO, s.access()).statusCode()).isEqualTo(201);

        var r = emCorrida("update", () -> pedir("DELETE", ROTA + "/BANK_SHARING", "", s.access()),
                () -> pedir("DELETE", ROTA + "/BANK_SHARING", "", s.access()));

        assertThat(r).extracting(HttpResponse::statusCode).as(vistos(r)).containsExactly(204, 404);
        assertThat(total(s, "revoked_at is not null")).isEqualTo(1);
        assertThat(auditadas(s, "CONSENT_REVOKED")).isEqualTo(1);
    }

    @Test
    void deve_revogar_o_novo_quando_o_delete_chega_durante_a_troca_de_versao() throws Exception {
        // prova: uma revogação nunca se perde · mata: DELETE que só enxerga a linha antiga, já encerrada, e responde 404
        // com o consentimento novo vigente
        Sessao s = entrar();
        assertThat(pedir("POST", ROTA, CONCESSAO, s.access()).statusCode()).isEqualTo(201);
        new JdbcTemplate(banco).update("update consents set policy_version = 'test-politica-antiga' "
                + "where user_id = ? and purpose = 'BANK_SHARING'", s.usuario());

        var r = emCorrida("insert", () -> pedir("POST", ROTA, CONCESSAO, s.access()),
                () -> pedir("DELETE", ROTA + "/BANK_SHARING", "", s.access()));

        assertThat(r).extracting(HttpResponse::statusCode).as(vistos(r)).containsExactly(201, 204);
        assertThat(total(s, "revoked_at is null")).isZero();
        assertThat(total(s, "true")).isEqualTo(2);
    }

    @Test
    void deve_conceder_de_novo_quando_o_post_chega_durante_a_revogacao() throws Exception {
        // prova: o POST não responde «vigente» sobre uma linha que está sendo encerrada · mata: ler sem a trava
        Sessao s = entrar();
        assertThat(pedir("POST", ROTA, CONCESSAO, s.access()).statusCode()).isEqualTo(201);

        var r = emCorrida("update", () -> pedir("DELETE", ROTA + "/BANK_SHARING", "", s.access()),
                () -> pedir("POST", ROTA, CONCESSAO, s.access()));

        assertThat(r).extracting(HttpResponse::statusCode).as(vistos(r)).containsExactly(204, 201);
        assertThat(total(s, "revoked_at is null")).isEqualTo(1);
        assertThat(total(s, "true")).isEqualTo(2);
    }
}
