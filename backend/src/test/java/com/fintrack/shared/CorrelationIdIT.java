package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

/**
 * ADR-0001 seção 2 (correlation-id) e mudança M7: {@code X-Correlation-Id} aceito se for UUID, senão gerado; vai
 * no header da resposta e no {@code ProblemDetail}. O erro usado é o que existe na Fase 0: rota protegida sem
 * token → 401 {@code unauthenticated}. A passagem pelo MDC e pelo log é provada em {@code LogMascaramentoIT}.
 */
@IntegrationTest
@Tag("observabilidade")
class CorrelationIdIT {

    private static final String ROTA = "/api/v1/rota-que-nao-existe";

    @Value("${local.server.port}")
    int porta;

    private HttpResponse<String> chamar(String correlationId) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + ROTA)).GET();
        if (correlationId != null) {
            b.header("X-Correlation-Id", correlationId);
        }
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> corpo(HttpResponse<String> r) {
        return (Map<String, Object>) new Yaml().load(r.body());
    }

    @Test
    void deve_gerar_um_uuid_no_header_e_no_problem_detail_quando_a_requisicao_nao_traz_correlation_id() throws Exception {
        // quando
        HttpResponse<String> r = chamar(null);

        // então
        String doHeader = r.headers().firstValue("X-Correlation-Id").orElseThrow();
        assertThat(UUID.fromString(doHeader)).hasToString(doHeader);
        assertThat(corpo(r).get("correlationId")).isEqualTo(doHeader);
    }

    @Test
    void deve_gerar_ids_diferentes_quando_duas_requisicoes_nao_trazem_correlation_id() throws Exception {
        // quando
        String primeiro = chamar(null).headers().firstValue("X-Correlation-Id").orElseThrow();
        String segundo = chamar(null).headers().firstValue("X-Correlation-Id").orElseThrow();

        // então
        assertThat(primeiro).isNotEqualTo(segundo);
    }

    @Test
    void deve_devolver_o_mesmo_id_quando_a_requisicao_traz_um_uuid_valido() throws Exception {
        // dado
        String enviado = UUID.randomUUID().toString();

        // quando
        HttpResponse<String> r = chamar(enviado);

        // então
        assertThat(r.headers().firstValue("X-Correlation-Id")).contains(enviado);
        assertThat(corpo(r).get("correlationId")).isEqualTo(enviado);
    }

    @Test
    void deve_trocar_por_um_uuid_novo_quando_o_valor_enviado_nao_e_uuid() throws Exception {
        // dado: valor livre vira injeção de log se for aceito
        String enviado = "isto-nao-e-um-uuid";

        // quando
        HttpResponse<String> r = chamar(enviado);

        // então
        String doHeader = r.headers().firstValue("X-Correlation-Id").orElseThrow();
        assertThat(doHeader).isNotEqualTo(enviado);
        assertThat(UUID.fromString(doHeader)).hasToString(doHeader);
        assertThat(corpo(r).get("correlationId")).isEqualTo(doHeader);
    }

    @Test
    void deve_responder_problem_detail_rfc_7807_quando_a_rota_protegida_e_chamada_sem_token() throws Exception {
        // quando
        HttpResponse<String> r = chamar(null);

        // então
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        Map<String, Object> c = corpo(r);
        assertThat(c.get("type")).isEqualTo("urn:fintrack:problem:unauthenticated");
        assertThat(c.get("status")).isEqualTo(401);
        assertThat(String.valueOf(c.get("title"))).isNotBlank().isNotEqualTo("null");
        assertThat(c.get("instance")).isEqualTo(ROTA);
    }
}
