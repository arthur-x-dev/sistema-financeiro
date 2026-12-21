package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0006, decisão D1: no modo {@code OPEN} (dev e test) ninguém vira {@code ADMIN} só por ser o primeiro e o cadastro
 * não se fecha. O contraponto de {@code PrimeiroUsuarioAdminIT}, com o banco igualmente vazio.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("seguranca")
class CadastroAbertoEmBancoVazioIT {

    @DynamicPropertySource
    static void bancoVazio(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void esvaziar() {
        jdbc.update("delete from consents");
        jdbc.update("delete from users");
    }

    private Response cadastrar(String email) {
        return RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .body(Cadastros.json(Cadastros.corpo(email))).post(Cadastros.ROTA);
    }

    @Test
    void deve_manter_o_primeiro_usuario_so_como_user_e_o_cadastro_aberto_quando_o_modo_e_open_e_o_banco_esta_vazio() {
        // quando
        Response primeiro = cadastrar(Cadastros.emailUnico());
        Response segundo = cadastrar(Cadastros.emailUnico());

        // então
        assertThat(primeiro.statusCode()).as(primeiro.asString()).isEqualTo(201);
        assertThat(primeiro.jsonPath().getList("roles", String.class)).containsExactly("USER");
        assertThat(segundo.statusCode()).as(segundo.asString()).isEqualTo(201);
        assertThat(segundo.jsonPath().getList("roles", String.class)).containsExactly("USER");
        assertThat(jdbc.queryForObject("select count(*) from users where 'ADMIN' = any(roles)", Integer.class)).isZero();
        assertThat(jdbc.queryForList("select array_to_string(roles, ',') from users", String.class))
                .containsOnly("USER");
    }
}
