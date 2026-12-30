package com.fintrack.accounts;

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
 * M-0047, B9: duas edições, edição contra exclusão e edição contra movimento de saldo. A primeira escrita fica presa
 * antes do commit (o arranjo do {@code PerfilConcorrenteIT}).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class ContaConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_047;

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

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

    private String contaDe(String access) throws Exception {
        HttpResponse<String> r = pedir("POST", "/api/v1/accounts", "{\"type\":\"CHECKING\",\"name\":\"Teste\","
                + "\"openingBalance\":{\"amount\":\"100.00\",\"currency\":\"BRL\"}}", access, null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return r.body().split("\"id\":\"")[1].split("\"")[0];
    }

    private Map<String, Object> linha(String id) {
        return new JdbcTemplate(banco).queryForMap(
                "select name, version, balance::text as balance, deleted_at from accounts where id = ?::uuid", id);
    }

    private interface Pedido {
        HttpResponse<String> enviar() throws Exception;
    }

    /** Segura a primeira escrita em {@code accounts}, deixa a segunda chegar à trava e solta as duas. */
    private List<HttpResponse<String>> emFila(Pedido primeiro, Pedido segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_conta() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_conta before update on accounts for each row "
                    + "execute function test_segura_conta()");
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
                sql(trava, "drop trigger test_segura_conta on accounts");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deve_gravar_uma_so_quando_duas_edicoes_chegam_com_a_mesma_etag() throws Exception {
        // prova: B9, um 200 e um 409 · mata: ler a versão, comparar em Java e gravar sem «where version = ?»
        String access = entrar();
        String id = contaDe(access);
        String rota = "/api/v1/accounts/" + id;

        List<HttpResponse<String>> r = emFila(
                () -> pedir("PATCH", rota, "{\"name\":\"Teste Primeira\"}", access, "\"0\""),
                () -> pedir("PATCH", rota, "{\"name\":\"Teste Segunda\"}", access, "\"0\""));

        assertThat(r).extracting(HttpResponse::statusCode).containsExactly(200, 409);
        assertThat(linha(id)).containsEntry("name", "Teste Primeira").containsEntry("version", 1L);
    }

    @Test
    void deve_responder_404_a_edicao_que_perde_para_a_exclusao() throws Exception {
        // prova: PATCH contra DELETE · mata: 409 para a conta excluída no meio
        // a falta de «deleted_at is null» quem acusa é o ContaNaPortaIT: aqui a exclusão sobe a versão antes
        String access = entrar();
        String id = contaDe(access);
        String rota = "/api/v1/accounts/" + id;

        List<HttpResponse<String>> r = emFila(() -> pedir("DELETE", rota, "", access, null),
                () -> pedir("PATCH", rota, "{\"name\":\"Teste Tarde\"}", access, "\"0\""));

        assertThat(r).extracting(HttpResponse::statusCode).containsExactly(204, 404);
        assertThat(linha(id)).containsEntry("name", "Teste");
        assertThat(linha(id).get("deleted_at")).isNotNull();
    }

    @Test
    void deve_somar_o_movimento_em_curso_quando_a_abertura_muda_ao_mesmo_tempo() throws Exception {
        // prova: seção 4.5, o saldo se desloca no próprio UPDATE · mata: ler o saldo sem trava, somar em Java e gravar
        // o resultado (o movimento se perde)
        String access = entrar();
        String id = contaDe(access);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        HttpResponse<String> r;
        try (Connection movimento = banco.getConnection()) {
            movimento.setAutoCommit(false);
            sql(movimento, "update accounts set balance = balance + 25 where id = '" + id + "'");
            Future<HttpResponse<String>> edicao = pool.submit(() -> pedir("PATCH", "/api/v1/accounts/" + id,
                    "{\"openingBalance\":{\"amount\":\"150.00\",\"currency\":\"BRL\"}}", access, "\"0\""));
            Awaits.PADRAO.until(() -> edicao.isDone() || esperandoTrava() >= 1);
            movimento.commit();
            r = edicao.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(linha(id)).containsEntry("balance", "175.0000");
    }
}
