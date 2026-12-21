package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.restassured.builder.ResponseBuilder;
import io.restassured.response.Response;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** O {@link ProblemaHttp} morde: cada desvio do contrato de erro que ele promete pegar é pego (como o ProblemaMatchersMordeTest). */
class ProblemaHttpTest {

    private static final String CAMINHO = "/api/v1/auth/register";
    private static final String CORRELACAO = UUID.randomUUID().toString();

    private static String corpo(String codigo, int status, String correlacao, String extra) {
        return "{\"type\":\"urn:fintrack:problem:" + codigo + "\",\"title\":\"" + Mensagens.ptBr("problem." + codigo + ".title")
                + "\",\"status\":" + status + ",\"detail\":\"" + Mensagens.ptBr("problem." + codigo + ".detail")
                + "\",\"instance\":\"" + CAMINHO + "\",\"correlationId\":\"" + correlacao + "\"" + extra + "}";
    }

    private static Response resposta(int status, String tipo, String corpo, String correlacaoNoHeader) {
        ResponseBuilder b = new ResponseBuilder().setStatusCode(status).setContentType(tipo).setBody(corpo);
        if (correlacaoNoHeader != null) {
            b.setHeader("X-Correlation-Id", correlacaoNoHeader);
        }
        return b.build();
    }

    @Test
    void deve_aceitar_o_problema_completo_quando_tudo_bate() {
        ProblemaHttp.exige(resposta(409, "application/problem+json", corpo("conflict", 409, CORRELACAO, ""), CORRELACAO),
                409, "conflict", CAMINHO);
        ProblemaHttp.exige(resposta(400, "application/problem+json", corpo("validation", 400, CORRELACAO,
                ",\"errors\":[{\"field\":\"email\",\"message\":\"inválido\"}]"), CORRELACAO), 400, "validation", CAMINHO);
    }

    @Test
    void deve_recusar_o_desvio_quando_o_problema_foge_do_contrato() {
        String bom = corpo("conflict", 409, CORRELACAO, "");
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/json", bom, CORRELACAO), 409, "conflict",
                CAMINHO)).as("tipo de mídia").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(500, "application/problem+json", bom, CORRELACAO), 409,
                "conflict", CAMINHO)).as("status").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/problem+json", bom, CORRELACAO), 409,
                "not-found", CAMINHO)).as("código").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/problem+json", bom, CORRELACAO), 409,
                "conflict", "/outro")).as("instance").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/problem+json", bom, null), 409, "conflict",
                CAMINHO)).as("sem cabeçalho de correlação").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/problem+json", bom,
                UUID.randomUUID().toString()), 409, "conflict", CAMINHO)).as("correlação diferente")
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/problem+json",
                corpo("conflict", 409, CORRELACAO, ",\"errors\":[]"), CORRELACAO), 409, "conflict", CAMINHO))
                .as("errors[] fora de validation").isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_recusar_validation_sem_errors_ou_com_item_incompleto_quando_o_codigo_e_validation() {
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(400, "application/problem+json",
                corpo("validation", 400, CORRELACAO, ""), CORRELACAO), 400, "validation", CAMINHO))
                .as("sem errors[]").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(400, "application/problem+json",
                corpo("validation", 400, CORRELACAO, ",\"errors\":[]"), CORRELACAO), 400, "validation", CAMINHO))
                .as("errors[] vazio").isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(400, "application/problem+json",
                corpo("validation", 400, CORRELACAO, ",\"errors\":[{\"field\":\"email\"}]"), CORRELACAO), 400,
                "validation", CAMINHO)).as("item sem message").isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_recusar_o_vazamento_quando_o_corpo_traz_nome_de_classe_ou_pilha() {
        String vazado = corpo("conflict", 409, CORRELACAO, ",\"trace\":\"org.springframework.dao.DuplicateKeyException\"");
        assertThatThrownBy(() -> ProblemaHttp.exige(resposta(409, "application/problem+json", vazado, CORRELACAO), 409,
                "conflict", CAMINHO)).isInstanceOf(AssertionError.class);
        assertThat(ProblemaHttp.campos(resposta(400, "application/problem+json", corpo("validation", 400, CORRELACAO,
                ",\"errors\":[{\"field\":\"email\",\"message\":\"x\"},{\"field\":\"password\",\"message\":\"y\"}]"),
                CORRELACAO))).containsExactly("email", "password");
    }
}
