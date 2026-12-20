package com.fintrack.testsupport;

import com.atlassian.oai.validator.restassured.OpenApiValidationFilter;
import io.restassured.RestAssured;
import io.restassured.config.RedirectConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.specification.RequestSpecification;
import java.nio.file.Path;

/**
 * Cliente RestAssured do E2E. {@link #comContrato} valida cada resposta contra o OpenAPI versionado e falha o
 * teste se a resposta o desobedece; {@link #semContrato} é só para rotas que não pertencem ao contrato
 * (infraestrutura, rota inexistente) e deve ser uma escolha explícita no teste.
 */
public final class ApiClient {

    private final int porta;
    private final Path contrato;

    private ApiClient(int porta, Path contrato) {
        this.porta = porta;
        this.contrato = contrato;
    }

    public static ApiClient comContrato(int porta, Path contrato) {
        return new ApiClient(porta, contrato);
    }

    public static ApiClient semContrato(int porta) {
        return new ApiClient(porta, null);
    }

    public int porta() {
        return porta;
    }

    public RequestSpecification requisicao() {
        RequestSpecification spec = RestAssured.given()
                .baseUri("http://localhost")
                .port(porta)
                .config(RestAssuredConfig.config().redirect(RedirectConfig.redirectConfig().followRedirects(false)));
        if (contrato != null) {
            spec = spec.filter(new OpenApiValidationFilter(contrato.toUri().toString()));
        }
        return spec;
    }
}
