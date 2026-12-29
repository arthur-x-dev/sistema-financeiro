package com.fintrack.shared.openapi;

import com.fintrack.shared.problem.FabricaDeProblemas;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

/**
 * Cabeçalho do contrato OpenAPI gerado pelo springdoc (snapshot em {@code docs/artifacts/api.yml}) e os exemplos de
 * erro: toda resposta {@code application/problem+json} ganha, se a rota não trouxe o seu, um exemplo montado pela
 * mesma fábrica que monta o erro de verdade (os textos vêm do bundle, não de literais duplicados nos controllers).
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    static final String PROBLEMA = "application/problem+json";
    private static final Locale LOCALE = Locale.forLanguageTag("pt-BR");
    private static final Map<Integer, String> CODIGO_POR_STATUS = Map.of(
            400, "validation", 401, "unauthenticated", 403, "forbidden", 404, "not-found", 409, "conflict",
            429, "rate-limited", 503, "provider-unavailable");

    /** Rotas em que o mesmo status tem um segundo código: o cliente precisa saber distinguir os dois. */
    private static final Map<String, String> SEGUNDO_CODIGO = Map.of("/api/v1/auth/refresh 401", "token-reused");

    /** O corpo desta rota não tem e-mail: o exemplo de 400 dela aponta o token. */
    private static final String REDEFINICAO = "/api/v1/auth/password/reset";

    /** Sem corpo nem e-mail: o exemplo de 400 aponta um parâmetro de paginação. */
    private static final String LISTAGEM_DE_USUARIOS = "/api/v1/admin/users";

    @Bean
    OpenAPI fintrackOpenApi() {
        // só o esquema: quem o exige é cada operação, para as públicas não pedirem token
        return new OpenAPI().info(new Info().title("FinTrack API").version("v1"))
                .components(new Components().addSecuritySchemes("bearer", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }

    @Bean
    OpenApiCustomizer exemplosDeErro(FabricaDeProblemas fabrica) {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((caminho, item) -> item.readOperations().forEach(operacao -> {
                if (operacao.getResponses() == null) {
                    return;
                }
                operacao.getResponses().forEach((status, resposta) -> {
                    MediaType midia = resposta.getContent() == null ? null : resposta.getContent().get(PROBLEMA);
                    String codigo = status.matches("\\d{3}") ? CODIGO_POR_STATUS.get(Integer.valueOf(status)) : null;
                    if (midia != null && codigo != null && midia.getExample() == null
                            && (midia.getExamples() == null || midia.getExamples().isEmpty())) {
                        midia.addExamples(codigo, new Example().value(exemplo(fabrica, status, codigo, caminho)));
                        String segundo = SEGUNDO_CODIGO.get(caminho + " " + status);
                        if (segundo != null) {
                            midia.addExamples(segundo,
                                    new Example().value(exemplo(fabrica, status, segundo, caminho)));
                        }
                    }
                });
            }));
        };
    }

    private static Map<String, Object> exemplo(FabricaDeProblemas fabrica, String status, String codigo, String caminho) {
        HttpStatus http = HttpStatus.valueOf(Integer.parseInt(status));
        var problema = fabrica.criar(http, codigo, caminho, LOCALE);
        problema.setProperty("correlationId", "7b0e5f2a-1c3d-4e5f-8a9b-0c1d2e3f4a5b");
        Map<String, Object> mapa = fabrica.comoMapa(problema);
        if (codigo.equals("validation")) {
            // LinkedHashMap, e não Map.of: a ordem das chaves vai para o docs/artifacts/api.yml (M-0028)
            Map<String, Object> erro = new LinkedHashMap<>();
            String campo = switch (caminho) {
                case REDEFINICAO -> "token";
                case LISTAGEM_DE_USUARIOS -> "size";
                default -> "email";
            };
            String chave = switch (caminho) {
                case REDEFINICAO -> "validation.reset-token";
                case LISTAGEM_DE_USUARIOS -> "validation.paginacao";
                default -> "jakarta.validation.constraints.Email.message";
            };
            erro.put("message", fabrica.texto(chave, LOCALE));
            erro.put("field", campo);
            mapa.put("errors", List.of(erro));
        }
        return mapa;
    }
}
