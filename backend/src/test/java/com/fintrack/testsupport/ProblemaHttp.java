package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O contrato de erro do ADR-0001 seção 2 e do ADR-0004 para quem fala HTTP de verdade (RestAssured), como o
 * {@link ProblemaMatchers} faz para MockMvc: {@code application/problem+json}, {@code type = urn:fintrack:problem:<codigo>},
 * {@code title}/{@code detail} do bundle pt-BR, {@code instance} = caminho, {@code correlationId} igual ao cabeçalho, nenhum
 * detalhe interno e, em {@code validation}, {@code errors[]} não vazio com {@code field} e {@code message}.
 */
public final class ProblemaHttp {

    private ProblemaHttp() {
    }

    public static void exige(Response resposta, int status, String codigo, String caminho) {
        assertThat(resposta.statusCode()).as("status (corpo: %s)", resposta.asString()).isEqualTo(status);
        assertThat(resposta.contentType()).as("Content-Type").startsWith("application/problem+json");
        Map<String, Object> corpo = JsonPath.read(resposta.asString(), "$");
        assertThat(corpo.get("type")).isEqualTo("urn:fintrack:problem:" + codigo);
        assertThat(corpo.get("status")).isEqualTo(status);
        assertThat(corpo.get("title")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".title"));
        assertThat(corpo.get("detail")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".detail"));
        assertThat(corpo.get("instance")).isEqualTo(caminho);
        String doHeader = resposta.header("X-Correlation-Id");
        assertThat(doHeader).as("header X-Correlation-Id").isNotBlank();
        assertThat(UUID.fromString(doHeader)).hasToString(doHeader);
        assertThat(corpo.get("correlationId")).isEqualTo(doHeader);
        ProblemaMatchers.semVazamento(resposta.asString());
        if (codigo.equals("validation")) {
            assertThat(status).as("validation só com status 400 (C3)").isEqualTo(400);
            assertThat(corpo.get("errors")).as("validation traz errors[] (C3)").isInstanceOf(List.class);
            List<?> erros = (List<?>) corpo.get("errors");
            assertThat(erros).as("errors[] não vazio (C3)").isNotEmpty();
            for (Object item : erros) {
                assertThat(item).isInstanceOf(Map.class);
                Map<?, ?> erro = (Map<?, ?>) item;
                assertThat(erro.get("field")).isInstanceOf(String.class);
                assertThat((String) erro.get("field")).isNotBlank();
                assertThat(erro.get("message")).isInstanceOf(String.class);
                assertThat((String) erro.get("message")).isNotBlank();
            }
        } else {
            assertThat(corpo).as("só validation traz errors[] (C3)").doesNotContainKey("errors");
        }
    }

    /** Os {@code errors[*].field} do corpo. */
    public static List<String> campos(Response resposta) {
        return JsonPath.read(resposta.asString(), "$.errors[*].field");
    }
}
