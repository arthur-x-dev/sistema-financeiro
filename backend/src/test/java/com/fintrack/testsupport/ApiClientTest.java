package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.atlassian.oai.validator.restassured.OpenApiValidationFilter.OpenApiValidationException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Prova que o filtro de contrato do {@link ApiClient} está de fato instalado (ADR-0002 B7): resposta que
 * desobedece ao OpenAPI derruba o teste. Usa um servidor JDK e um contrato mínimo, sem a aplicação.
 */
@Tag("contrato")
class ApiClientTest {


    private HttpServer servidor;

    @AfterEach
    void parar() {
        if (servidor != null) {
            servidor.stop(0);
        }
    }

    private int servirCorpo(String corpo) throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/itens/1", troca -> {
            byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(200, bytes.length);
            troca.getResponseBody().write(bytes);
            troca.close();
        });
        servidor.start();
        return servidor.getAddress().getPort();
    }

    private static Path mini() throws java.net.URISyntaxException {
        return Path.of(ApiClientTest.class.getResource("/openapi/mini.yml").toURI());
    }

    @Test
    void deve_deixar_passar_a_resposta_quando_ela_obedece_ao_contrato() throws Exception {
        // dado
        int porta = servirCorpo("{\"id\":1,\"nome\":\"test-item\"}");

        // quando
        int status = ApiClient.comContrato(porta, mini()).requisicao().get("/itens/1").statusCode();

        // então
        assertThat(status).isEqualTo(200);
    }

    @Test
    void deve_falhar_o_teste_quando_a_resposta_desobedece_ao_contrato() throws Exception {
        // dado: id como texto e campo extra, ambos proibidos pelo contrato
        int porta = servirCorpo("{\"id\":\"um\",\"nome\":\"test-item\",\"extra\":true}");

        // quando e então
        assertThatThrownBy(() -> ApiClient.comContrato(porta, mini()).requisicao().get("/itens/1"))
                .isInstanceOf(OpenApiValidationException.class);
    }

    @Test
    void deve_falhar_o_teste_quando_a_rota_nao_existe_no_contrato() throws Exception {
        // dado
        int porta = servirCorpo("{\"id\":1,\"nome\":\"test-item\"}");

        // quando e então
        assertThatThrownBy(() -> ApiClient.comContrato(porta, mini()).requisicao().get("/fora-do-contrato"))
                .isInstanceOf(OpenApiValidationException.class);
    }

    @Test
    void deve_ignorar_o_contrato_quando_o_teste_pede_explicitamente_sem_contrato() throws IOException {
        // dado
        int porta = servirCorpo("{\"id\":\"um\"}");

        // quando
        int status = ApiClient.semContrato(porta).requisicao().get("/itens/1").statusCode();

        // então
        assertThat(status).isEqualTo(200);
    }

}
