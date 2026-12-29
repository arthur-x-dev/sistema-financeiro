package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.ProblemaMatchers;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;

/**
 * M-0042 no Tomcat real: as rotas de produto e as que a fatia não tem (OpenAPI, porta de gestão) respondem o erro
 * com corpo mesmo quando o {@code Accept} é ilegível.
 */
@IntegrationTest
@Tag("contrato-http")
class AcceptMalformadoIT {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String ILEGIVEL = ";;;";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    int porta;

    @Value("${local.management.port}")
    int portaDeGestao;

    // prova: o 401 e o 429 do login, os que o usuário vê, saem com corpo e o 429 com Retry-After · mata: corrigir só
    // o handleExceptionInternal, deixando as exceções do FinTrack como estão
    @Test
    void deve_responder_401_e_429_com_problem_detail_no_login_quando_o_accept_e_ilegivel() throws Exception {
        String corpo = Cadastros.json(Map.of("email", Cadastros.emailUnico(), "password", "test-senha-errada-12345"));
        HttpResponse<String> resposta = null;
        for (int i = 0; i < 5; i++) {
            resposta = pedir(porta, "POST", LOGIN, corpo);
            exige(resposta, 401, "unauthenticated", LOGIN);
        }

        resposta = pedir(porta, "POST", LOGIN, corpo);

        exige(resposta, 429, "rate-limited", LOGIN);
        assertThat(resposta.headers().firstValue("Retry-After")).isPresent();
    }

    // prova: C1 no 409 e no 400 de rota de produto · mata: resposta() ou validacao() sem o Content-Type
    @Test
    void deve_responder_409_e_400_com_problem_detail_no_cadastro_quando_o_accept_e_ilegivel() throws Exception {
        String conta = Cadastros.json(Cadastros.corpo(Cadastros.emailUnico()));
        assertThat(HTTP.send(requisicao(porta, "POST", Cadastros.ROTA, conta, "application/json"),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(201);

        exige(pedir(porta, "POST", Cadastros.ROTA, conta), 409, "conflict", Cadastros.ROTA);
        HttpResponse<String> invalido = pedir(porta, "POST", Cadastros.ROTA, "{}");
        assertThat(invalido.statusCode()).isEqualTo(400);
        assertThat(invalido.body()).contains("urn:fintrack:problem:validation", "\"errors\"");
    }

    // prova: o contexto da porta de gestão e o springdoc passam pelo mesmo tratador · mata: correção por
    // WebMvcConfigurer ou filtro registrado só no contexto principal
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/actuator/health", "/actuator/prometheus"})
    void deve_responder_406_com_problem_detail_na_porta_de_gestao_quando_o_accept_e_ilegivel(String rota)
            throws Exception {
        exige(pedir(portaDeGestao, "GET", rota, null), 406, "not-acceptable", rota);
    }

    @Test
    void deve_responder_406_com_problem_detail_no_openapi_quando_o_accept_e_ilegivel() throws Exception {
        exige(pedir(porta, "GET", "/v3/api-docs", null), 406, "not-acceptable", "/v3/api-docs");
    }

    // prova: GUARDA do comportamento atual (verde antes e depois): o que se escreve fora do MVC (segurança e /error)
    // já sai com corpo · mata: um filtro novo que rejeite o Accept antes da segurança
    @Test
    void deve_continuar_com_corpo_quando_quem_responde_e_a_seguranca_ou_o_despacho_de_erro() throws Exception {
        exige(pedir(porta, "GET", "/api/v1/users/me", null), 401, "unauthenticated", "/api/v1/users/me");
        exige(pedir(porta, "GET", "/error", null), 404, "not-found", "/error");
    }

    private HttpResponse<String> pedir(int destino, String metodo, String rota, String corpo)
            throws IOException, InterruptedException {
        return HTTP.send(requisicao(destino, metodo, rota, corpo, ILEGIVEL), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest requisicao(int destino, String metodo, String rota, String corpo, String accept) {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + destino + rota))
                .header("Accept", accept)
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        return pedido.build();
    }

    private static void exige(HttpResponse<String> r, int status, String codigo, String instance) {
        assertThat(r.statusCode()).as("status (corpo: %s)", r.body()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).as("Content-Type")
                .startsWith("application/problem+json");
        Map<String, Object> corpo = JsonPath.read(r.body(), "$");
        assertThat(corpo.get("type")).isEqualTo("urn:fintrack:problem:" + codigo);
        assertThat(corpo.get("status")).isEqualTo(status);
        assertThat(corpo.get("title")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".title"));
        assertThat(corpo.get("detail")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".detail"));
        assertThat(corpo.get("instance")).isEqualTo(instance);
        assertThat(corpo.get("correlationId")).isEqualTo(r.headers().firstValue("X-Correlation-Id").orElse(null));
        ProblemaMatchers.semVazamento(r.body());
    }
}
