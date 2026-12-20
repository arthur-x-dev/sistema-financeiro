package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/**
 * Cabeçalhos de segurança no contexto REAL (ADR-0002 4.2 «Headers e CORS»; mudança M6): o que a fatia
 * {@code @WebMvcTest} prova com a fundação montada à mão, aqui sai da aplicação inteira, com os filtros na ordem
 * de produção. A resposta é a única que existe sem credencial: o 401 de {@code /api/v1}.
 */
@IntegrationTest
@Tag("seguranca")
class CabecalhosDeSegurancaIT {

    @Value("${local.server.port}")
    int porta;

    private HttpResponse<String> get(String caminho) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + porta + caminho)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deve_mandar_os_cabecalhos_de_seguranca_quando_a_api_responde_401() throws Exception {
        // quando
        HttpResponse<String> r = get("/api/v1/rota-que-nao-existe");

        // então
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(r.headers().firstValue("X-Frame-Options")).contains("DENY");
        assertThat(r.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(r.headers().firstValue("Cache-Control").orElse("")).containsIgnoringCase("no-store");
    }

    @Test
    void deve_mandar_um_unico_cache_control_quando_a_api_responde_401() throws Exception {
        // quando
        HttpResponse<String> r = get("/api/v1/rota-que-nao-existe");

        // então: o filtro da M6 e o do Spring Security não podem se somar em dois cabeçalhos
        assertThat(r.headers().allValues("Cache-Control")).hasSize(1);
        assertThat(r.headers().allValues("Referrer-Policy")).hasSize(1);
    }

    @Test
    void deve_nao_mandar_hsts_quando_o_perfil_e_test_e_o_transporte_e_http() throws Exception {
        assertThat(get("/api/v1/rota-que-nao-existe").headers().firstValue("Strict-Transport-Security")).isEmpty();
    }

    @Test
    void deve_mandar_nosniff_tambem_quando_a_rota_e_de_infraestrutura() throws Exception {
        // quando: o contrato do springdoc é público no perfil test
        HttpResponse<String> r = get("/v3/api-docs");

        // então
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
    }
}
