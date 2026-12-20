package com.fintrack.testsupport;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;

/**
 * O {@link ProblemaMatchers} morde (regra C3 do ADR-0004): {@code validation} sem {@code errors[]}, com
 * {@code errors} vazio, com item sem {@code field} ou {@code message}, ou com status diferente de 400 reprova; o
 * mesmo corpo sem {@code errors} passa para um código que não é {@code validation}.
 */
class ProblemaMatchersMordeTest {

    private static final String CAMINHO = "/api/v1/exemplo/x";

    private static MvcResult resultado(int status, String codigo, String extra) throws Exception {
        String correlacao = UUID.randomUUID().toString();
        MockHttpServletResponse r = new MockHttpServletResponse();
        r.setStatus(status);
        r.setContentType("application/problem+json");
        r.setHeader("X-Correlation-Id", correlacao);
        r.getWriter().write("{\"type\":\"urn:fintrack:problem:" + codigo + "\",\"title\":\""
                + Mensagens.ptBr("problem." + codigo + ".title") + "\",\"status\":" + status + ",\"detail\":\""
                + Mensagens.ptBr("problem." + codigo + ".detail") + "\",\"instance\":\"" + CAMINHO
                + "\",\"correlationId\":\"" + correlacao + "\"" + extra + "}");
        MvcResult m = mock(MvcResult.class);
        when(m.getResponse()).thenReturn(r);
        return m;
    }

    @Test
    void deve_aceitar_validation_quando_ha_errors_com_field_e_message() throws Exception {
        MvcResult r = resultado(400, "validation", ",\"errors\":[{\"field\":\"nome\",\"message\":\"x\"}]");

        assertThatCode(() -> problema(400, "validation", CAMINHO).match(r)).doesNotThrowAnyException();
    }

    @Test
    void deve_reprovar_validation_quando_nao_ha_errors() throws Exception {
        MvcResult r = resultado(400, "validation", "");

        assertThatThrownBy(() -> problema(400, "validation", CAMINHO).match(r)).isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_reprovar_validation_quando_errors_e_vazio() throws Exception {
        MvcResult r = resultado(400, "validation", ",\"errors\":[]");

        assertThatThrownBy(() -> problema(400, "validation", CAMINHO).match(r)).isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_reprovar_validation_quando_um_item_nao_tem_field() throws Exception {
        MvcResult r = resultado(400, "validation", ",\"errors\":[{\"message\":\"x\"}]");

        assertThatThrownBy(() -> problema(400, "validation", CAMINHO).match(r)).isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_reprovar_validation_quando_um_item_tem_message_em_branco() throws Exception {
        MvcResult r = resultado(400, "validation", ",\"errors\":[{\"field\":\"nome\",\"message\":\" \"}]");

        assertThatThrownBy(() -> problema(400, "validation", CAMINHO).match(r)).isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_reprovar_validation_quando_o_status_nao_e_400() throws Exception {
        MvcResult r = resultado(405, "validation", ",\"errors\":[{\"field\":\"nome\",\"message\":\"x\"}]");

        assertThatThrownBy(() -> problema(405, "validation", CAMINHO).match(r)).isInstanceOf(AssertionError.class);
    }

    @Test
    void deve_aceitar_request_rejected_400_quando_nao_ha_errors() throws Exception {
        MvcResult r = resultado(400, "request-rejected", "");

        assertThatCode(() -> problema(400, "request-rejected", CAMINHO).match(r)).doesNotThrowAnyException();
    }
}
