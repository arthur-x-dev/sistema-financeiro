package com.fintrack.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Cabeçalhos de toda resposta de {@code /api/v1} (ADR-0001 seção 2; ADR-0002 4.2 «Headers»; mudança M6): nada de
 * cache de dado financeiro em navegador ou proxy, sem sniffing, sem moldura, referrer fechado. Valem para o
 * sucesso, para o erro de validação, para o 404 e para o 401, porque o vazamento por cache acontece justamente na
 * resposta que ninguém olha.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("seguranca")
class CabecalhosDeApiWebTest {

    @Autowired
    MockMvc mvc;

    private MockHttpServletResponse chamar(MockHttpServletRequestBuilder requisicao) throws Exception {
        return mvc.perform(requisicao).andReturn().getResponse();
    }

    private List<MockHttpServletResponse> respostasDeApi() throws Exception {
        // o 401 vem sem usuário; as demais, com um. O 500 não entra: sem o handler global a exceção escapa do
        // MockMvc e mascararia estes casos; os cabeçalhos do 500 são de filtro, os mesmos destes quatro.
        MockHttpServletResponse naoAutenticada = chamar(get("/api/v1/exemplo/ok"));
        MockHttpServletResponse sucesso = chamar(get("/api/v1/exemplo/ok").with(
                org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("u")));
        MockHttpServletResponse invalida = chamar(post("/api/v1/exemplo/itens").contentType(MediaType.APPLICATION_JSON)
                .content("{}").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("u")));
        MockHttpServletResponse inexistente = chamar(get("/api/v1/exemplo/nao-existe").with(
                org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("u")));
        return List.of(naoAutenticada, sucesso, invalida, inexistente);
    }

    @Test
    void deve_mandar_cache_control_no_store_quando_a_resposta_e_de_api_v1_em_sucesso_ou_erro() throws Exception {
        for (MockHttpServletResponse r : respostasDeApi()) {
            // então: status só para o relatório; o valor tem no-store e nada que autorize guardar
            assertThat(r.getHeader("Cache-Control")).as("Cache-Control do %d", r.getStatus())
                    .isNotNull().containsIgnoringCase("no-store")
                    .doesNotContainIgnoringCase("public").doesNotContainPattern("(?i)max-age=[1-9]");
        }
    }

    @Test
    void deve_mandar_nosniff_e_x_frame_options_deny_quando_a_resposta_e_de_api_v1() throws Exception {
        for (MockHttpServletResponse r : respostasDeApi()) {
            assertThat(r.getHeader("X-Content-Type-Options")).as("nosniff do %d", r.getStatus()).isEqualTo("nosniff");
            assertThat(r.getHeader("X-Frame-Options")).as("X-Frame-Options do %d", r.getStatus()).isEqualTo("DENY");
        }
    }

    @Test
    void deve_mandar_referrer_policy_no_referrer_quando_a_resposta_e_de_api_v1() throws Exception {
        for (MockHttpServletResponse r : respostasDeApi()) {
            assertThat(r.getHeader("Referrer-Policy")).as("Referrer-Policy do %d", r.getStatus())
                    .isEqualTo("no-referrer");
        }
    }

    @Test
    @WithMockUser
    void deve_mandar_um_unico_valor_por_cabecalho_de_seguranca_quando_filtros_se_somam() throws Exception {
        // dado: dois filtros escrevendo o mesmo cabeçalho viram «nosniff, nosniff» ou dois Cache-Control
        MockHttpServletResponse r = chamar(get("/api/v1/exemplo/ok"));

        // então
        for (String nome : List.of("Cache-Control", "X-Content-Type-Options", "X-Frame-Options", "Referrer-Policy")) {
            assertThat(r.getHeaders(nome)).as(nome).hasSize(1);
        }
    }
}
