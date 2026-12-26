package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.CaixaDeEmail;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.DoisPapeis;
import com.fintrack.testsupport.RelogioDeTeste;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0007 sobre os dois papéis da decisão D5: a V4 não faz GRANT nem REVOKE, e {@code refresh_tokens} nasce com DML para
 * {@code fintrack_app} por privilégio padrão. Só LÊ o Postgres singleton de {@link DoisPapeis}
 * (docs/references/privilegios-do-postgres-em-teste.md, regra 1).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("seguranca")
class LoginComPapelRestritoIT {

    @DynamicPropertySource
    static void bancoComDoisPapeis(DynamicPropertyRegistry registro) {
        DoisPapeis.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @org.springframework.beans.factory.annotation.Autowired
    com.fintrack.auth.application.port.in.PurgeExpiredTokens limpeza;

    private Response postar(String rota, Map<String, Object> corpo) {
        return RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .body(Cadastros.json(corpo)).post(rota);
    }

    private static String comoDono(String sql) throws SQLException {
        try (Connection c = DoisPapeis.comoDono().getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void deve_entrar_pelo_papel_restrito_quando_a_aplicacao_e_fintrack_app() throws SQLException {
        // prova: o login funciona com o papel da aplicação; DML sim, TRUNCATE não · mata: V4 que revoga DML ou concede TRUNCATE
        String email = Cadastros.emailUnico();
        postar(Cadastros.ROTA, Cadastros.corpo(email)).then().statusCode(201);

        Response r = postar("/api/v1/auth/login", Map.of("email", email, "password", Cadastros.SENHA));

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(comoDono("select count(*) from refresh_tokens t join users u on u.id = t.user_id where u.email = '"
                + email + "'")).isEqualTo("1");
        for (String privilegio : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
            assertThat(comoDono("select has_table_privilege('fintrack_app', 'refresh_tokens', '" + privilegio + "')"))
                    .as(privilegio).isEqualTo("t");
        }
        assertThat(comoDono("select has_table_privilege('fintrack_app', 'refresh_tokens', 'TRUNCATE')"))
                .isEqualTo("f");
    }

    @Test
    void deve_rotacionar_e_revogar_pelo_papel_restrito_quando_a_aplicacao_e_fintrack_app() throws SQLException {
        // prova: M-0008 com o papel da aplicação (UPDATE, trava e trilha) · mata: trava que exige privilégio de dono
        String email = Cadastros.emailUnico();
        postar(Cadastros.ROTA, Cadastros.corpo(email)).then().statusCode(201);
        Response login = postar("/api/v1/auth/login", Map.of("email", email, "password", Cadastros.SENHA));
        String cookie = login.header("Set-Cookie").split(";")[0];

        Response renovado = RestAssured.given().baseUri("http://localhost").port(porta).header("Cookie", cookie)
                .post("/api/v1/auth/refresh");
        Response reuso = RestAssured.given().baseUri("http://localhost").port(porta).header("Cookie", cookie)
                .post("/api/v1/auth/refresh");

        assertThat(renovado.statusCode()).as(renovado.asString()).isEqualTo(200);
        assertThat(reuso.statusCode()).as(reuso.asString()).isEqualTo(401);
        assertThat(reuso.asString()).contains("urn:fintrack:problem:token-reused");
        assertThat(comoDono("select count(*) from refresh_tokens t join users u on u.id = t.user_id where u.email = '"
                + email + "' and t.revoked_at is null")).isEqualTo("0");
    }

    @Test
    void deve_redefinir_a_senha_pelo_papel_restrito_quando_a_aplicacao_e_fintrack_app() throws SQLException {
        // prova: M-0011 com o papel da aplicação (V5 sem GRANT, travas e trilha) · mata: V5 que revoga DML; trava que
        // exige privilégio de dono
        String email = Cadastros.emailUnico();
        postar(Cadastros.ROTA, Cadastros.corpo(email)).then().statusCode(201);
        postar("/api/v1/auth/login", Map.of("email", email, "password", Cadastros.SENHA)).then().statusCode(200);

        postar("/api/v1/auth/password/forgot", Map.of("email", email)).then().statusCode(202);
        String token = CaixaDeEmail.aguardar(email, 1).get(0).token();
        Response r = postar("/api/v1/auth/password/reset",
                Map.of("token", token, "password", "test-senha-nova-de-teste-123"));

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(204);
        assertThat(comoDono("select count(*) from refresh_tokens t join users u on u.id = t.user_id where u.email = '"
                + email + "' and t.revoked_at is null")).isEqualTo("0");
        assertThat(comoDono("select has_table_privilege('fintrack_app', 'password_reset_tokens', 'TRUNCATE')"))
                .isEqualTo("f");
    }

    @Test
    void deve_sair_e_expurgar_pelo_papel_restrito_quando_a_aplicacao_e_fintrack_app() throws SQLException {
        // prova: M-0009 com o papel da aplicação (V6 sem GRANT; DELETE nas três tabelas; lock do ShedLock) · mata: V6 que
        // revoga DML ou concede TRUNCATE; expurgo que exige o dono
        String email = Cadastros.emailUnico();
        postar(Cadastros.ROTA, Cadastros.corpo(email)).then().statusCode(201);
        Response login = postar("/api/v1/auth/login", Map.of("email", email, "password", Cadastros.SENHA));
        String cookie = login.header("Set-Cookie").split(";")[0];
        String access = login.jsonPath().getString("accessToken");

        Response saida = RestAssured.given().baseUri("http://localhost").port(porta).header("Cookie", cookie)
                .header("Authorization", "Bearer " + access).post("/api/v1/auth/logout");

        assertThat(saida.statusCode()).as(saida.asString()).isEqualTo(204);
        assertThat(comoDono("select count(*) from refresh_tokens t join users u on u.id = t.user_id where u.email = '"
                + email + "' and t.revoked_at is null")).isEqualTo("0");
        String jti = String.valueOf(com.fintrack.testsupport.ChaveJwtDeTeste.claims(access).get("jti"));
        assertThat(comoDono("select count(*) from revoked_access_tokens where jti = '" + jti + "'")).isEqualTo("1");

        comoDono("update revoked_access_tokens set expires_at = '1990-01-01Z' where jti = '" + jti + "' returning 1");
        limpeza.purge();

        assertThat(comoDono("select count(*) from revoked_access_tokens where jti = '" + jti + "'")).isEqualTo("0");
        assertThat(comoDono("select has_table_privilege('fintrack_app', 'revoked_access_tokens', 'TRUNCATE')"))
                .isEqualTo("f");
    }
}
