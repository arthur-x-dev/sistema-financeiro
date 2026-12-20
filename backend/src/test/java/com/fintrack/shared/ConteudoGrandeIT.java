package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.Mensagens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

/**
 * ADR-0004 (P2 e regra C2): o 413 de verdade, com o Tomcat e a segurança reais. O {@code DispatcherServlet} resolve o
 * multipart antes de achar a rota, então um corpo acima do limite padrão (1 MB por arquivo) estoura em qualquer URL
 * que passe pela segurança. Como ainda não há rota pública de produto, o pedido vai para {@code /error}, liberado no
 * {@code SecurityConfig}; o que se prova é o código de erro, não a rota. O caso de fatia, sem Tomcat, está em
 * {@code ContratoDeErroWebTest}.
 */
@IntegrationTest
@Tag("contrato-http")
class ConteudoGrandeIT {

    private static final String FRONTEIRA = "fronteira-exemplo-m0024";

    @Value("${local.server.port}")
    int porta;

    @SuppressWarnings("unchecked")
    @Test
    void deve_responder_413_content_too_large_em_problem_json_quando_o_multipart_passa_do_limite() throws Exception {
        // dado: uma parte de 2 MB, o dobro do limite padrão do Spring
        byte[] arquivo = new byte[2 * 1024 * 1024];
        Arrays.fill(arquivo, (byte) 'x');
        byte[] cabeca = ("--" + FRONTEIRA + "\r\nContent-Disposition: form-data; name=\"exemplo_parte\"; "
                + "filename=\"grande.bin\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] cauda = ("\r\n--" + FRONTEIRA + "--\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] corpo = new byte[cabeca.length + arquivo.length + cauda.length];
        System.arraycopy(cabeca, 0, corpo, 0, cabeca.length);
        System.arraycopy(arquivo, 0, corpo, cabeca.length, arquivo.length);
        System.arraycopy(cauda, 0, corpo, cabeca.length + arquivo.length, cauda.length);

        // quando
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/error"))
                        .header("Content-Type", "multipart/form-data; boundary=" + FRONTEIRA)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(corpo)).build(),
                HttpResponse.BodyHandlers.ofString());

        // então: C1, C2 e C7
        assertThat(r.statusCode()).isEqualTo(413);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        Map<String, Object> problema = (Map<String, Object>) new Yaml().load(r.body());
        assertThat(problema.get("type")).isEqualTo("urn:fintrack:problem:content-too-large");
        assertThat(problema.get("status")).isEqualTo(413);
        assertThat(problema.get("title")).isEqualTo(Mensagens.ptBr("problem.content-too-large.title"));
        assertThat(problema.get("detail")).isEqualTo(Mensagens.ptBr("problem.content-too-large.detail"));
        assertThat(problema.get("correlationId")).isNotNull();
    }
}
