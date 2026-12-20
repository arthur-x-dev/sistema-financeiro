package com.fintrack.shared.web;

import static com.fintrack.testsupport.ProblemaMatchers.campos;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static com.fintrack.testsupport.ProblemaMatchers.semVazamento;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.Mensagens;
import exemplo.fundacaohttp.ControladorDeContrato;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * O contrato de erro do ADR-0001 seção 2 numa fatia {@code @WebMvcTest} com a segurança e a fundação REAIS e um
 * controller de teste fora de {@code com.fintrack}: todo erro é {@code ProblemDetail} com {@code type},
 * {@code title}, {@code status}, {@code detail}, {@code instance} e {@code correlationId}; em validação,
 * {@code errors[{field,message}]}. Texto sempre por chave de {@code messages_pt_BR} (B20) e nunca com detalhe
 * interno. Só usa tipos do Spring e do JDK: compila hoje e falha por comportamento.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
class ContratoDeErroWebTest {

    private static final String BASE = "/api/v1/exemplo";

    @Autowired
    MockMvc mvc;

    // ---- validação (400 validation) ----------------------------------------------------------------------

    @Test
    @WithMockUser
    void deve_responder_400_validation_com_um_erro_por_campo_quando_o_corpo_viola_as_regras() throws Exception {
        // quando
        MvcResult r = mvc.perform(post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nome\":\"\",\"quantidade\":0}"))
                .andExpect(problema(400, "validation", BASE + "/itens"))
                .andReturn();

        // então: um item por campo violado, cada um com field e message
        String corpo = r.getResponse().getContentAsString();
        assertThat(campos(corpo)).containsExactlyInAnyOrder("nome", "quantidade");
        jsonPath("$.errors[?(@.field=='nome')].message").exists().match(r);
        jsonPath("$.errors[*].message").isNotEmpty().match(r);
    }

    @Test
    @WithMockUser
    void deve_usar_a_mensagem_do_bundle_quando_a_validacao_do_campo_falha() throws Exception {
        // quando
        mvc.perform(post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nome\":\"  \",\"quantidade\":1}"))

                // então: o texto de @NotBlank é a chave do bundle, não o texto embutido do Hibernate Validator
                .andExpect(problema(400, "validation", BASE + "/itens"))
                .andExpect(jsonPath("$.errors[0].field").value("nome"))
                .andExpect(jsonPath("$.errors[0].message")
                        .value(Mensagens.ptBr("jakarta.validation.constraints.NotBlank.message")));
    }

    @Test
    @WithMockUser
    void deve_interpolar_o_parametro_da_restricao_quando_a_mensagem_do_bundle_tem_placeholder() throws Exception {
        // quando
        MvcResult r = mvc.perform(post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nome\":\"x\",\"quantidade\":0}"))
                .andExpect(problema(400, "validation", BASE + "/itens"))
                .andReturn();

        // então: «{value}» não chega ao usuário
        String mensagem = jsonPathString(r, "$.errors[0].message");
        assertThat(mensagem).isNotBlank().doesNotContain("{", "}");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_apontando_o_campo_quando_o_corpo_traz_campo_desconhecido() throws Exception {
        // dado: M5, mass assignment explícito em vez de ignorado em silêncio
        String corpo = "{\"nome\":\"ok\",\"quantidade\":1,\"roles\":[\"ADMIN\"]}";

        // quando
        MvcResult r = mvc.perform(post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON).content(corpo))

                // então
                .andExpect(problema(400, "validation", BASE + "/itens"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("roles");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_sem_vazar_o_parser_quando_o_json_e_malformado() throws Exception {
        // quando
        MvcResult r = mvc.perform(post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nome\": \"sem fechar"))

                // então: nada de «Unexpected end-of-input», nome de classe ou posição do parser
                .andExpect(problema(400, "validation", BASE + "/itens"))
                .andReturn();
        semVazamento(r.getResponse().getContentAsString());
        assertThat(r.getResponse().getContentAsString()).doesNotContainIgnoringCase("unexpected", "end-of-input");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_no_campo_quando_o_tipo_do_valor_nao_confere() throws Exception {
        // quando
        MvcResult r = mvc.perform(post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nome\":\"ok\",\"quantidade\":\"muitos\"}"))

                // então
                .andExpect(problema(400, "validation", BASE + "/itens"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("quantidade");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_no_parametro_quando_a_restricao_da_query_falha() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/limite").param("limite", "0"))

                // então
                .andExpect(problema(400, "validation", BASE + "/limite"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("limite");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_no_parametro_quando_o_parametro_obrigatorio_falta() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/limite"))

                // então
                .andExpect(problema(400, "validation", BASE + "/limite"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("limite");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_no_parametro_quando_o_id_da_rota_nao_e_uuid() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/por-uuid/isto-nao-e-uuid"))

                // então
                .andExpect(problema(400, "validation", BASE + "/por-uuid/isto-nao-e-uuid"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("id");
    }

    // ---- not-found, conflict, forbidden, 401, 5xx --------------------------------------------------------------

    @Test
    @WithMockUser
    void deve_responder_404_not_found_quando_a_rota_nao_existe() throws Exception {
        mvc.perform(get(BASE + "/nao-existe"))
                .andExpect(problema(404, "not-found", BASE + "/nao-existe"));
    }

    @Test
    @WithMockUser
    void deve_responder_409_conflict_quando_o_lock_otimista_do_spring_falha() throws Exception {
        mvc.perform(get(BASE + "/otimista"))
                .andExpect(problema(409, "conflict", BASE + "/otimista"));
    }

    @Test
    @WithMockUser
    void deve_responder_409_conflict_quando_o_lock_otimista_da_jpa_falha() throws Exception {
        mvc.perform(get(BASE + "/otimista-jpa"))
                .andExpect(problema(409, "conflict", BASE + "/otimista-jpa"));
    }

    @Test
    @WithMockUser(roles = "USER")
    void deve_responder_403_forbidden_quando_o_papel_nao_basta() throws Exception {
        mvc.perform(get(BASE + "/so-admin"))
                .andExpect(problema(403, "forbidden", BASE + "/so-admin"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void deve_responder_200_quando_o_papel_basta() throws Exception {
        // guarda contra um 403 para todo mundo
        mvc.perform(get(BASE + "/so-admin")).andExpect(jsonPath("$.situacao").value("admin"));
    }

    @Test
    void deve_responder_401_unauthenticated_quando_nao_ha_credencial() throws Exception {
        mvc.perform(get(BASE + "/ok"))
                .andExpect(problema(401, "unauthenticated", BASE + "/ok"));
    }

    @Test
    @WithMockUser
    void deve_responder_500_internal_sem_detalhe_interno_quando_o_controller_explode() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/explode"))

                // então: o detail é o do bundle; o texto da exceção (SQL, classe) fica só no log
                .andExpect(problema(500, "internal", BASE + "/explode"))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("password_hash", "segredo", "ClasseInterna");
    }

    @Test
    @WithMockUser
    void deve_responder_problem_json_quando_o_metodo_nao_e_permitido() throws Exception {
        // quando
        MvcResult r = mvc.perform(post(BASE + "/ok"))

                // então: todo erro é ProblemDetail do FinTrack, também o que o Spring gera sozinho
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("application/problem+json")))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.startsWith("urn:fintrack:problem:")))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andReturn();
        semVazamento(r.getResponse().getContentAsString());
    }

    @Test
    @WithMockUser
    void deve_responder_problem_json_quando_o_content_type_nao_e_suportado() throws Exception {
        mvc.perform(post(BASE + "/itens").contentType(MediaType.TEXT_PLAIN).content("nome=x"))
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("application/problem+json")))
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.startsWith("urn:fintrack:problem:")));
    }

    // ---- correlation-id e idioma -------------------------------------------------------------------------------

    @Test
    @WithMockUser
    void deve_devolver_o_correlation_id_enviado_no_header_e_no_corpo_quando_e_uuid() throws Exception {
        // dado
        String enviado = UUID.randomUUID().toString();

        // então
        mvc.perform(get(BASE + "/nao-existe").header("X-Correlation-Id", enviado))
                .andExpect(header().string("X-Correlation-Id", enviado))
                .andExpect(jsonPath("$.correlationId").value(enviado));
    }

    @Test
    @WithMockUser
    void deve_usar_o_texto_pt_br_quando_o_idioma_pedido_nao_existe_nem_o_do_sistema_vale() throws Exception {
        // dado: a suíte roda com user.language=tr; sem fallback para o locale do sistema a chave cairia no bundle raiz
        for (String idioma : List.of("fr-FR", "tr-TR", "pt-BR")) {
            // quando
            mvc.perform(get(BASE + "/nao-existe").header("Accept-Language", idioma))

                    // então
                    .andExpect(problema(404, "not-found", BASE + "/nao-existe"));
        }
    }

    @Test
    @WithMockUser
    void deve_usar_pt_br_quando_a_requisicao_nao_traz_idioma() throws Exception {
        mvc.perform(get(BASE + "/nao-existe"))
                .andExpect(jsonPath("$.title").value(Mensagens.ptBr("problem.not-found.title")));
    }

    private static String jsonPathString(MvcResult r, String expressao) throws Exception {
        return com.jayway.jsonpath.JsonPath.read(r.getResponse().getContentAsString(), expressao);
    }
}
