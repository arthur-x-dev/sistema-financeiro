package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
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
import org.yaml.snakeyaml.Yaml;

/** ADR-0001 seção 4 (Fase 0) e ADR-0002 B15/4.2: Actuator só na porta de gestão, e só o que foi decidido. */
@IntegrationTest
@Tag("observabilidade")
class ActuatorIT {

    @Value("${local.server.port}")
    int portaDaAplicacao;

    @Value("${local.management.port}")
    int portaDeGestao;

    private HttpResponse<String> get(int porta, String caminho) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + porta + caminho)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deve_usar_portas_diferentes_quando_a_gestao_e_separada() {
        assertThat(portaDeGestao).isNotEqualTo(portaDaAplicacao);
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_responder_up_na_porta_de_gestao_quando_postgres_redis_e_rabbitmq_estao_de_pe() throws Exception {
        // quando
        HttpResponse<String> r = get(portaDeGestao, "/actuator/health");

        // então
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(((Map<String, Object>) new Yaml().load(r.body())).get("status")).isEqualTo("UP");
    }

    @Test
    void deve_expor_metricas_da_jvm_no_formato_prometheus_quando_a_gestao_serve_o_scrape() throws Exception {
        // quando
        HttpResponse<String> r = get(portaDeGestao, "/actuator/prometheus");

        // então
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("jvm_memory_used_bytes");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/prometheus", "/actuator/info"})
    void deve_responder_404_na_porta_da_aplicacao_quando_o_actuator_e_pedido_la(String caminho) throws Exception {
        assertThat(get(portaDaAplicacao, caminho).statusCode()).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/env", "/actuator/heapdump", "/actuator/threaddump", "/actuator/beans",
        "/actuator/configprops", "/actuator/mappings", "/actuator/loggers", "/actuator/metrics"})
    void deve_responder_404_nas_duas_portas_quando_o_endpoint_perigoso_e_pedido(String caminho) throws Exception {
        assertThat(get(portaDeGestao, caminho).statusCode()).as("porta de gestão").isEqualTo(404);
        assertThat(get(portaDaAplicacao, caminho).statusCode()).as("porta da aplicação").isEqualTo(404);
    }
}
