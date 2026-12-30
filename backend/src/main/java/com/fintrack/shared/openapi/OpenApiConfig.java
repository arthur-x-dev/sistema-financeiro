package com.fintrack.shared.openapi;

import com.fintrack.shared.problem.FabricaDeProblemas;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityScheme;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;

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
            413, "content-too-large", 429, "rate-limited", 503, "provider-unavailable");

    /** Rotas em que o mesmo status tem um segundo código: o cliente precisa saber distinguir os dois. */
    private static final Map<String, String> SEGUNDO_CODIGO = Map.of("/api/v1/auth/refresh 401", "token-reused");

    /** Do handler ao documento: o que só os tipos Java sabem viaja na operação e sai antes da publicação. */
    private static final String CAMPO = "x-exemplo-campo";
    private static final String CAMINHO = "x-exemplo-caminho";
    private static final String UUID_DE_EXEMPLO = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b";

    /** O {@code errors[]} do exemplo de 400: o campo e a chave da mensagem no bundle. */
    private record Campo(String nome, String chave) {
    }

    @Bean
    OpenAPI fintrackOpenApi() {
        // só o esquema: quem o exige é cada operação, para as públicas não pedirem token
        return new OpenAPI().info(new Info().title("FinTrack API").version("v1"))
                .components(new Components().addSecuritySchemes("bearer", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }

    @Bean
    OperationCustomizer campoDosExemplos() {
        return (operacao, handler) -> {
            ExemploDeCampo declarado = handler.getMethodAnnotation(ExemploDeCampo.class);
            Campo campo = declarado != null ? new Campo(declarado.campo(), declarado.chave()) : doCorpo(handler);
            if (campo != null) {
                operacao.addExtension(CAMPO, campo);
            }
            ExemploDeCaminho caminho = handler.getMethodAnnotation(ExemploDeCaminho.class);
            if (caminho != null) {
                operacao.addExtension(CAMINHO, caminho);
            }
            return operacao;
        };
    }

    @Bean
    OpenApiCustomizer exemplosDeErro(FabricaDeProblemas fabrica) {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((caminho, item) -> item.readOperations().forEach(operacao -> {
                Map<String, Object> extensoes = Objects.requireNonNullElse(operacao.getExtensions(), Map.of());
                Campo doHandler = (Campo) (extensoes.isEmpty() ? null : extensoes.remove(CAMPO));
                ExemploDeCaminho excecao =
                        (ExemploDeCaminho) (extensoes.isEmpty() ? null : extensoes.remove(CAMINHO));
                if (operacao.getResponses() == null) {
                    return;
                }
                List<Parameter> parametros = Objects.requireNonNullElse(operacao.getParameters(), List.of());
                Campo campo = doHandler != null ? doHandler : dosParametros(parametros);
                operacao.getResponses().forEach((status, resposta) -> {
                    MediaType midia = resposta.getContent() == null ? null : resposta.getContent().get(PROBLEMA);
                    String codigo = status.matches("\\d{3}") ? CODIGO_POR_STATUS.get(Integer.valueOf(status)) : null;
                    if (midia != null && codigo != null && midia.getExample() == null
                            && (midia.getExamples() == null || midia.getExamples().isEmpty())) {
                        String instance = instance(caminho, parametros, status, campo, excecao);
                        midia.addExamples(codigo,
                                new Example().value(exemplo(fabrica, status, codigo, instance, campo)));
                        String segundo = SEGUNDO_CODIGO.get(caminho + " " + status);
                        if (segundo != null) {
                            midia.addExamples(segundo,
                                    new Example().value(exemplo(fabrica, status, segundo, instance, campo)));
                        }
                    }
                });
            }));
        };
    }

    /** O campo que o corpo recusa: o do {@code @Email}, ou o primeiro que não pode faltar; {@code null} sem nenhum. */
    private static Campo doCorpo(HandlerMethod handler) {
        List<Field> campos = Arrays.stream(handler.getMethodParameters())
                .filter(p -> p.hasParameterAnnotation(RequestBody.class))
                .flatMap(p -> Arrays.stream(p.getParameterType().getDeclaredFields()))
                .toList();
        for (Field campo : campos) {
            Email email = campo.getAnnotation(Email.class);
            if (email != null) {
                return campo(campo, email.message());
            }
        }
        for (Field campo : campos) {
            NotNull naoNulo = campo.getAnnotation(NotNull.class);
            if (naoNulo != null) {
                return campo(campo, naoNulo.message());
            }
            NotBlank naoVazio = campo.getAnnotation(NotBlank.class);
            if (naoVazio != null) {
                return campo(campo, naoVazio.message());
            }
        }
        return null;
    }

    /** A mensagem da restrição é {@code {chave}}. */
    private static Campo campo(Field campo, String mensagem) {
        return new Campo(campo.getName(), mensagem.substring(1, mensagem.length() - 1));
    }

    private static Campo dosParametros(List<Parameter> parametros) {
        return parametros.stream()
                .filter(p -> "header".equals(p.getIn()) && Boolean.TRUE.equals(p.getRequired()))
                .map(p -> new Campo(p.getName(), "validation.obrigatorio"))
                .findFirst()
                .or(() -> parametros.stream()
                        .filter(p -> tipado(p.getSchema()))
                        .map(p -> new Campo(p.getName(), "validation.tipo"))
                        .findFirst())
                .orElse(new Campo("body", "validation.corpo"));
    }

    private static boolean tipado(Schema<?> esquema) {
        return esquema != null && (esquema.getEnum() != null || "uuid".equals(esquema.getFormat())
                || "integer".equals(esquema.getType())
                || esquema.getTypes() != null && esquema.getTypes().contains("integer"));
    }

    /** O caminho com os parâmetros preenchidos; no 400, o que é o campo recusado leva um valor inválido. */
    private static String instance(String caminho, List<Parameter> parametros, String status, Campo campo,
            ExemploDeCaminho excecao) {
        String instance = caminho;
        for (Parameter p : parametros) {
            if (!"path".equals(p.getIn())) {
                continue;
            }
            List<?> valores = p.getSchema() == null ? null : p.getSchema().getEnum();
            String valor = valores == null ? UUID_DE_EXEMPLO : String.valueOf(valores.getFirst());
            if (excecao != null && excecao.status().equals(status) && excecao.parametro().equals(p.getName())) {
                valor = excecao.valor();
            }
            if (status.equals("400") && campo.nome().equals(p.getName())) {
                valor = "exemplo-invalido";
            }
            instance = instance.replace("{" + p.getName() + "}", valor);
        }
        return instance;
    }

    private static Map<String, Object> exemplo(FabricaDeProblemas fabrica, String status, String codigo,
            String instance, Campo campo) {
        HttpStatus http = HttpStatus.valueOf(Integer.parseInt(status));
        var problema = fabrica.criar(http, codigo, instance, LOCALE);
        problema.setProperty("correlationId", "7b0e5f2a-1c3d-4e5f-8a9b-0c1d2e3f4a5b");
        Map<String, Object> mapa = fabrica.comoMapa(problema);
        if (codigo.equals("validation")) {
            // LinkedHashMap, e não Map.of: a ordem das chaves vai para o docs/artifacts/api.yml (M-0028)
            Map<String, Object> erro = new LinkedHashMap<>();
            erro.put("message", fabrica.texto(campo.chave(), LOCALE));
            erro.put("field", campo.nome());
            mapa.put("errors", List.of(erro));
        }
        return mapa;
    }
}
