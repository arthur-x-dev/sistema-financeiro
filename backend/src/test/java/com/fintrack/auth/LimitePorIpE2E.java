package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.test.context.TestPropertySource;

/**
 * M-0010, o limite por IP nas rotas, com os números de produção, em contexto próprio e com o Redis limpo antes e depois
 * (ADR-0002 4.2): todos os pedidos saem de {@code 127.0.0.1}.
 */
@E2ETest
@TestPropertySource(properties = {
    "fintrack.rate-limit.login-por-minuto-por-ip=30",
    "fintrack.rate-limit.cadastro-por-hora-por-ip=10"})
@Tag("seguranca")
class LimitePorIpE2E {

    private static final String LOGIN = "/api/v1/auth/login";

    @Autowired
    RedisConnectionFactory redis;

    @BeforeEach
    @AfterEach
    void limpar() {
        try (RedisConnection c = redis.getConnection()) {
            c.serverCommands().flushDb();
        }
    }

    private static Response entrar(ApiClient api, String forjado) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("email", Cadastros.emailUnico());
        c.put("password", "test-senha-errada-12345");
        var pedido = api.requisicao().contentType("application/json").body(Cadastros.json(c));
        if (forjado != null) {
            pedido = pedido.header("X-Forwarded-For", forjado);
        }
        return pedido.post(LOGIN);
    }

    private static Response cadastrar(ApiClient api, String email) {
        return api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
    }

    @Test
    void deve_recusar_o_31o_login_do_minuto_com_emails_diferentes(ApiClient api) {
        // prova: 30/min por IP, seja qual for o e-mail, e o X-Forwarded-For não muda o IP · mata: limite só por e-mail;
        // confiar no cabeçalho
        for (int i = 1; i <= 30; i++) {
            assertThat(entrar(api, "198.51.100." + i).statusCode()).as("pedido %d", i).isEqualTo(401);
        }

        Response r = entrar(api, "198.51.100.200");

        ProblemaHttp.exige(r, 429, "rate-limited", LOGIN);
        assertThat(r.header("Retry-After")).matches("[12]");
    }

    @Test
    void deve_recusar_o_11o_cadastro_da_hora_contando_o_repetido_e_nao_o_invalido(ApiClient api) {
        // prova: 10/h por IP; o 409 conta (é o que freia a enumeração da D2) e o 400 não · mata: contar só o 201;
        // limitar antes da validação
        String repetido = Cadastros.emailUnico();
        for (int i = 0; i < 15; i++) {
            ApiClient.semContrato(api.porta()).requisicao().contentType("application/json").body("{}")
                    .post(Cadastros.ROTA).then().statusCode(400);
        }
        cadastrar(api, repetido).then().statusCode(201);
        for (int i = 0; i < 9; i++) {
            cadastrar(api, repetido).then().statusCode(409);
        }

        Response r = cadastrar(api, Cadastros.emailUnico());

        ProblemaHttp.exige(r, 429, "rate-limited", Cadastros.ROTA);
        assertThat(Integer.parseInt(r.header("Retry-After"))).isBetween(300, 360);
    }
}
