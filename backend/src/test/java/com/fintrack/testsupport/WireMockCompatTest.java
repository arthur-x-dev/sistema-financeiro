package com.fintrack.testsupport;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.web.client.RestClient;

/**
 * Verificação de compatibilidade do modo de WireMock escolhido (ADR-0002 B6 e seção 10): o
 * {@code wiremock-standalone} embutido na JVM, no classpath do Spring Boot 4 (Jetty 12 gerenciado), serve os
 * cenários que a Fase 3 usa: sucesso, 429, 500, reset de conexão e timeout.
 */
@Tag("contrato")
class WireMockCompatTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private HttpResponse<String> chamar(String caminho, Duration limite) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(wm.baseUrl() + caminho)).timeout(limite).GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deve_responder_o_stub_configurado_quando_o_cliente_chama_sucesso_429_e_500() throws Exception {
        // dado
        wm.stubFor(get(urlEqualTo("/ok")).willReturn(aResponse().withStatus(200).withBody("{\"ok\":true}")));
        wm.stubFor(get(urlEqualTo("/limite")).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "7")));
        wm.stubFor(get(urlEqualTo("/quebrado")).willReturn(aResponse().withStatus(500)));

        // quando
        HttpResponse<String> ok = chamar("/ok", Duration.ofSeconds(2));
        HttpResponse<String> limite = chamar("/limite", Duration.ofSeconds(2));
        HttpResponse<String> quebrado = chamar("/quebrado", Duration.ofSeconds(2));

        // então
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).isEqualTo("{\"ok\":true}");
        assertThat(limite.statusCode()).isEqualTo(429);
        assertThat(limite.headers().firstValue("Retry-After")).contains("7");
        assertThat(quebrado.statusCode()).isEqualTo(500);
    }

    @Test
    void deve_falhar_com_excecao_de_io_quando_o_stub_reseta_a_conexao() {
        // dado
        wm.stubFor(get(urlEqualTo("/reset")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        // quando e então
        assertThatThrownBy(() -> chamar("/reset", Duration.ofSeconds(2))).isInstanceOf(IOException.class);
    }

    @Test
    void deve_estourar_o_timeout_do_cliente_quando_o_stub_atrasa_a_resposta() {
        // dado
        wm.stubFor(get(urlEqualTo("/lento")).willReturn(aResponse().withStatus(200).withFixedDelay(2_000)));

        // quando e então
        assertThatThrownBy(() -> chamar("/lento", Duration.ofMillis(300))).isInstanceOf(HttpTimeoutException.class);
    }

    @Test
    void deve_atender_o_restclient_do_spring_7_quando_o_adapter_usa_o_cliente_http_do_framework() {
        // dado
        wm.stubFor(get(urlEqualTo("/spring")).willReturn(aResponse().withStatus(200).withBody("test-corpo")));

        // quando
        String corpo = RestClient.create(wm.baseUrl()).get().uri("/spring").retrieve().body(String.class);

        // então
        assertThat(corpo).isEqualTo("test-corpo");
    }

    @Test
    void deve_manter_o_jetty_fora_do_classpath_quando_usa_o_wiremock_standalone_embutido() {
        // então: o standalone traz o Jetty sombreado; Jetty "solto" no classpath é o conflito que o ADR-0002 teme
        assertThatThrownBy(() -> Class.forName("org.eclipse.jetty.server.Server"))
                .isInstanceOf(ClassNotFoundException.class);
    }
}
