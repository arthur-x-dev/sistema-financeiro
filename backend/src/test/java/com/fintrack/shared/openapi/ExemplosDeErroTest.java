package com.fintrack.shared.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.problem.FabricaDeProblemas;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.SequencedCollection;
import java.util.SequencedMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

/**
 * A tabela status → código do customizer de exemplos de erro (M-0006) tem de bater com o catálogo do ADR-0004 seção 2:
 * o exemplo de uma resposta {@code application/problem+json} nunca pode trazer um {@code type} cujo status, no catálogo,
 * seja outro, e os códigos de status único do ADR-0001 (400, 403, 404, 409, 429, 503) e o 401 têm de ganhar exemplo.
 */
class ExemplosDeErroTest {

    /** O catálogo do ADR-0004 seção 2: código → status. Só os códigos que têm uma linha de status própria. */
    private static final Map<String, Integer> CATALOGO = Map.ofEntries(
            Map.entry("validation", 400), Map.entry("unauthenticated", 401), Map.entry("token-reused", 401),
            Map.entry("forbidden", 403), Map.entry("not-found", 404), Map.entry("conflict", 409),
            Map.entry("rate-limited", 429), Map.entry("provider-unavailable", 503),
            Map.entry("method-not-allowed", 405), Map.entry("not-acceptable", 406),
            Map.entry("content-too-large", 413), Map.entry("unsupported-media-type", 415));

    /** Códigos do ADR-0001 cujo exemplo o customizer tem de gerar sozinho: status → código esperado. */
    private static final Map<Integer, String> ESPERADO = Map.of(
            400, "validation", 401, "unauthenticated", 403, "forbidden", 404, "not-found", 409, "conflict",
            429, "rate-limited", 503, "provider-unavailable");

    private static final String PREFIXO = "urn:fintrack:problem:";

    @Test
    void deve_dar_a_cada_status_do_adr_o_exemplo_com_o_codigo_e_o_status_do_catalogo_quando_gera_os_exemplos() {
        Map<Integer, Map<?, ?>> exemplos = gerar();

        assertThat(exemplos.keySet()).as("status 4xx/5xx que ganharam exemplo")
                .containsAll(ESPERADO.keySet());
        ESPERADO.forEach((status, codigo) -> {
            Map<?, ?> exemplo = exemplos.get(status);
            assertThat(exemplo.get("type")).as("type do exemplo do status %s", status).isEqualTo(PREFIXO + codigo);
            assertThat(exemplo.get("status")).as("status do exemplo do status %s", status).isEqualTo(status);
        });
    }

    @Test
    void deve_gerar_so_exemplo_cujo_codigo_e_status_batem_com_o_catalogo_quando_se_prova_todo_status_de_erro() {
        gerar().forEach((status, exemplo) -> {
            String type = String.valueOf(exemplo.get("type"));
            assertThat(type).as("type do exemplo do status %s", status).startsWith(PREFIXO);
            String codigo = type.substring(PREFIXO.length());
            assertThat(CATALOGO).as("o código %s do status %s existe no catálogo do ADR-0004", codigo, status)
                    .containsKey(codigo);
            assertThat(CATALOGO.get(codigo)).as("status do código %s no catálogo", codigo).isEqualTo(status);
            assertThat(exemplo.get("status")).as("status dentro do exemplo do status %s", status).isEqualTo(status);
        });
    }

    @Test
    void deve_montar_todo_exemplo_com_mapas_de_ordem_definida_quando_gera_os_exemplos() {
        // M-0028: a ordem das chaves vai para o docs/artifacts/api.yml. Map.of e HashMap não a definem (Map.of a troca
        // de uma JVM para outra), então a afirmação é sobre o tipo: comparar só a ordem passaria em parte das execuções.
        gerar().forEach((status, exemplo) -> exigirOrdemDefinida("exemplo do status " + status, exemplo));
    }

    @Test
    void deve_listar_message_antes_de_field_no_exemplo_de_validation_como_no_api_yml_versionado() {
        Object errors = gerar().get(400).get("errors");
        Object erro = ((List<?>) errors).getFirst();

        assertThat(erro).as("o item de errors[] tem ordem definida").isInstanceOf(SequencedMap.class);
        assertThat(List.copyOf(((Map<?, ?>) erro).keySet()))
                .isEqualTo(List.of("message", "field"));
    }

    private static void exigirOrdemDefinida(String onde, Object valor) {
        if (valor instanceof Map<?, ?> mapa) {
            assertThat(mapa).as(onde).isInstanceOf(SequencedMap.class);
            mapa.forEach((chave, filho) -> exigirOrdemDefinida(onde + "." + chave, filho));
        } else if (valor instanceof Collection<?> colecao) {
            assertThat(colecao).as(onde).isInstanceOf(SequencedCollection.class);
            colecao.forEach(filho -> exigirOrdemDefinida(onde + "[]", filho));
        }
    }

    /** Roda o customizer sobre uma operação com resposta {@code application/problem+json} em todo status 400 a 599. */
    private static Map<Integer, Map<?, ?>> gerar() {
        ResourceBundleMessageSource mensagens = new ResourceBundleMessageSource();
        mensagens.setBasename("messages");
        mensagens.setDefaultEncoding("UTF-8");
        ApiResponses respostas = new ApiResponses();
        for (int status = 400; status <= 599; status++) {
            respostas.addApiResponse(String.valueOf(status), new ApiResponse().description("teste")
                    .content(new Content().addMediaType("application/problem+json", new MediaType())));
        }
        OpenAPI openApi = new OpenAPI().path("/api/v1/teste-exemplos",
                new PathItem().get(new Operation().responses(respostas)));

        new OpenApiConfig().exemplosDeErro(new FabricaDeProblemas(mensagens)).customise(openApi);

        Map<Integer, Map<?, ?>> exemplos = new TreeMap<>();
        respostas.forEach((status, resposta) -> {
            MediaType midia = resposta.getContent().get("application/problem+json");
            if (midia.getExamples() == null || midia.getExamples().isEmpty()) {
                return;
            }
            Object valor = midia.getExamples().values().iterator().next().getValue();
            exemplos.put(Integer.valueOf(status), (Map<?, ?>) valor);
        });
        return exemplos;
    }
}
