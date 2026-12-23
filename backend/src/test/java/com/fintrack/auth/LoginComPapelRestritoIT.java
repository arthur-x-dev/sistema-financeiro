package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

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
}
