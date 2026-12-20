package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.test.web.servlet.ResultMatcher;

/**
 * O contrato de erro do ADR-0001 seção 2, como {@link ResultMatcher} para MockMvc: RFC 7807 com
 * {@code type = urn:fintrack:problem:<codigo>}, {@code title} e {@code detail} vindos do bundle pt-BR
 * ({@code problem.<codigo>.title|detail}), {@code instance} = caminho, {@code correlationId} igual ao header e
 * nenhum vazamento de nome de classe, SQL ou pilha.
 */
public final class ProblemaMatchers {

    private static final Pattern VAZAMENTO = Pattern.compile(
            "(?i)(com\\.fintrack|java\\.|jakarta\\.|org\\.springframework|tools\\.jackson|hibernate|\\bat [a-z]+\\.|select \\*|exception)");

    private ProblemaMatchers() {
    }

    public static ResultMatcher problema(int statusEsperado, String codigo, String caminho) {
        return resultado -> {
            status().is(statusEsperado).match(resultado);
            assertThat(resultado.getResponse().getContentType()).as("Content-Type")
                    .startsWith("application/problem+json");
            jsonPath("$.type").value("urn:fintrack:problem:" + codigo).match(resultado);
            jsonPath("$.status").value(statusEsperado).match(resultado);
            jsonPath("$.title").value(Mensagens.ptBr("problem." + codigo + ".title")).match(resultado);
            jsonPath("$.detail").value(Mensagens.ptBr("problem." + codigo + ".detail")).match(resultado);
            jsonPath("$.instance").value(caminho).match(resultado);
            String doHeader = resultado.getResponse().getHeader("X-Correlation-Id");
            assertThat(doHeader).as("header X-Correlation-Id").isNotBlank();
            assertThat(UUID.fromString(doHeader)).hasToString(doHeader);
            jsonPath("$.correlationId").value(doHeader).match(resultado);
            semVazamento(resultado.getResponse().getContentAsString());
        };
    }

    /** Nada de nome de classe, SQL, exceção ou pilha no corpo (a regra «erro não revela a implementação»). */
    public static void semVazamento(String corpo) {
        assertThat(corpo).as("corpo do erro não vaza detalhe interno").doesNotContainPattern(VAZAMENTO);
    }

    /** Lê {@code errors[*].field} do corpo. */
    public static java.util.List<String> campos(String corpo) {
        return JsonPath.read(corpo, "$.errors[*].field");
    }
}
