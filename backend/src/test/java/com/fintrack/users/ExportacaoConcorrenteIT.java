package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0014: dois pedidos de exportação ao mesmo tempo. A tabela fica travada para escrita até os dois estarem dentro. */
@E2ETest
@Tag("concorrencia")
@Tag("lgpd")
class ExportacaoConcorrenteIT {

    private static final String ROTA = "/api/v1/users/me/data-exports";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource banco;

    private static Response pedir(ApiClient api, String access) {
        return api.requisicao().header("Authorization", "Bearer " + access).contentType("application/json")
                .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA))).post(ROTA);
    }

    @Test
    void deve_criar_um_so_pedido_quando_dois_chegam_juntos(ApiClient api)
            throws SQLException, InterruptedException, java.util.concurrent.ExecutionException,
            java.util.concurrent.TimeoutException {
        // prova: os dois viram o mesmo pedido, sem 500 · mata: procurar e depois inserir sem índice único (duas
        // linhas); índice sem tratar o conflito (500); auditar os dois
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        UUID usuario = UUID.fromString(c.jsonPath().getString("id"));
        String access = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login")
                .jsonPath().getString("accessToken");

        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Response> um;
            CompletableFuture<Response> outro;
            try (Connection trava = banco.getConnection(); Statement s = trava.createStatement()) {
                trava.setAutoCommit(false);
                s.execute("lock table data_exports in exclusive mode");
                um = CompletableFuture.supplyAsync(
                        () -> pedir(api, access), threads);
                outro = CompletableFuture.supplyAsync(
                        () -> pedir(api, access), threads);
                Awaits.PADRAO.until(() -> jdbc.queryForObject("select count(*) from pg_stat_activity "
                        + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class) >= 2);
                trava.rollback();
            }

            Response a = um.get(30, TimeUnit.SECONDS);
            Response b = outro.get(30, TimeUnit.SECONDS);
            assertThat(a.statusCode()).as(a.asString()).isEqualTo(202);
            assertThat(b.statusCode()).as(b.asString()).isEqualTo(202);
            assertThat(a.jsonPath().getString("id")).isEqualTo(b.jsonPath().getString("id"));
        } finally {
            threads.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from data_exports where user_id = ?", Integer.class, usuario))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where actor_user_id = ? and action = "
                + "'DATA_EXPORT_REQUESTED'", Integer.class, usuario)).isEqualTo(1);
    }
}
