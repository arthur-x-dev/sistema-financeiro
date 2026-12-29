package com.fintrack.shared.web;

import static com.fintrack.testsupport.ProblemaMatchers.campos;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static com.fintrack.testsupport.ProblemaMatchers.semVazamento;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * interno. Desde a M-0024, o catálogo de 14 códigos do ADR-0004: 405, 406, 413, 415, o resto dos 4xx
 * ({@code request-rejected}) e dos 5xx ({@code internal}). Só usa tipos do Spring e do JDK: compila hoje e falha
 * por comportamento.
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

    // ---- protocolo: 405, 406, 413, 415 (ADR-0004 C2, C6, C7) ---------------------------------------------------

    @Test
    @WithMockUser
    void deve_responder_405_method_not_allowed_com_allow_quando_o_metodo_nao_e_permitido() throws Exception {
        // quando: POST numa rota só de GET
        MvcResult r = mvc.perform(post(BASE + "/ok"))

                // então: código próprio (não «validation»), problem+json, e Allow diz o que a rota aceita (C6)
                .andExpect(problema(405, "method-not-allowed", BASE + "/ok"))
                .andReturn();
        String allow = r.getResponse().getHeader("Allow");
        assertThat(allow).as("Allow").isNotBlank().doesNotContain("*").contains("GET");
        assertThat(r.getResponse().getContentAsString()).doesNotContain("errors");
    }

    @Test
    @WithMockUser
    void deve_listar_no_allow_so_os_metodos_da_rota_quando_ela_e_so_de_post() throws Exception {
        // quando
        MvcResult r = mvc.perform(delete(BASE + "/itens"))

                // então: o Allow vem da rota, não de uma lista fixa
                .andExpect(problema(405, "method-not-allowed", BASE + "/itens"))
                .andReturn();
        assertThat(r.getResponse().getHeader("Allow")).isNotBlank().doesNotContain("*").contains("POST")
                .doesNotContain("GET");
    }

    @Test
    @WithMockUser
    void deve_responder_415_unsupported_media_type_com_accept_quando_o_content_type_nao_e_suportado() throws Exception {
        // quando
        MvcResult r = mvc.perform(post(BASE + "/itens").contentType(MediaType.TEXT_PLAIN).content("nome=x"))

                // então: código próprio e Accept com os tipos aceitos (C6); Accept-Patch só existe no PATCH
                .andExpect(problema(415, "unsupported-media-type", BASE + "/itens"))
                .andReturn();
        assertThat(r.getResponse().getHeader("Accept")).as("Accept").isNotBlank().contains("application/json");
        assertThat(r.getResponse().getHeader("Accept-Patch")).as("Accept-Patch no POST").isNull();
    }

    @Test
    @WithMockUser
    void deve_trazer_accept_patch_no_415_quando_o_metodo_e_patch() throws Exception {
        // quando
        MvcResult r = mvc.perform(patch(BASE + "/itens/abc").contentType(MediaType.TEXT_PLAIN).content("nome=x"))

                // então
                .andExpect(problema(415, "unsupported-media-type", BASE + "/itens/abc"))
                .andReturn();
        assertThat(r.getResponse().getHeader("Accept")).as("Accept").isNotBlank().contains("application/json");
        assertThat(r.getResponse().getHeader("Accept-Patch")).as("Accept-Patch").isNotBlank()
                .contains("application/json");
    }

    @Test
    @WithMockUser
    void deve_responder_406_not_acceptable_em_problem_json_quando_o_accept_pede_so_xml() throws Exception {
        // quando: C7, o corpo é JSON mesmo com Accept: application/xml (RFC 9110 §12.1)
        MvcResult r = mvc.perform(get(BASE + "/ok").accept(MediaType.APPLICATION_XML))

                // então: o matcher exige o Content-Type problem+json e o contrato inteiro
                .andExpect(problema(406, "not-acceptable", BASE + "/ok"))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("errors");
    }

    @Test
    @WithMockUser
    void deve_responder_413_content_too_large_quando_o_corpo_passa_do_limite() throws Exception {
        // quando: a exceção de limite de upload chega ao advice (nenhuma rota de produto a lança hoje, M-0041)
        mvc.perform(post(BASE + "/grande"))

                // então: código próprio, nada de «validation» sem campo
                .andExpect(problema(413, "content-too-large", BASE + "/grande"));
    }

    // ---- 400 validation por cabeçalho, cookie ou parte ausentes (ADR-0004 seção 3) -----------------------------

    @Test
    @WithMockUser
    void deve_responder_400_validation_com_o_nome_do_cabecalho_quando_o_cabecalho_obrigatorio_falta() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/com-cabecalho"))

                // então: errors[].field é o nome do cabeçalho
                .andExpect(problema(400, "validation", BASE + "/com-cabecalho"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("X-Exemplo-Cabecalho");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_com_o_nome_do_cookie_quando_o_cookie_obrigatorio_falta() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/com-cookie"))

                // então
                .andExpect(problema(400, "validation", BASE + "/com-cookie"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("exemplo_cookie");
    }

    @Test
    @WithMockUser
    void deve_responder_400_validation_com_o_nome_da_parte_quando_a_parte_do_multipart_falta() throws Exception {
        // quando: multipart sem a parte «exemplo_parte»
        MvcResult r = mvc.perform(multipart(BASE + "/com-parte").file("outra", "x".getBytes()))

                // então
                .andExpect(problema(400, "validation", BASE + "/com-parte"))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly("exemplo_parte");
    }

    @Test
    @WithMockUser
    void deve_responder_200_quando_cabecalho_cookie_e_parte_vem_no_pedido() throws Exception {
        // guarda contra um 400 para todo mundo
        mvc.perform(get(BASE + "/com-cabecalho").header("X-Exemplo-Cabecalho", "valor"))
                .andExpect(jsonPath("$.valor").value("valor"));
        mvc.perform(get(BASE + "/com-cookie").cookie(new jakarta.servlet.http.Cookie("exemplo_cookie", "valor")))
                .andExpect(jsonPath("$.valor").value("valor"));
        mvc.perform(multipart(BASE + "/com-parte").file("exemplo_parte", "x".getBytes()))
                .andExpect(jsonPath("$.nome").exists());
    }

    // ---- request-rejected e internal: o resto, mantendo o status (C4) ------------------------------------------

    @ParameterizedTest(name = "status {0}")
    @ValueSource(ints = {400, 410, 418})
    @WithMockUser
    void deve_responder_request_rejected_com_o_status_original_quando_o_controller_lanca_outro_4xx(int status)
            throws Exception {
        // quando: ResponseStatusException sem linha na tabela; o 400 prova que «validation» não é o 400 genérico
        MvcResult r = mvc.perform(get(BASE + "/status/" + status))

                // então
                .andExpect(problema(status, "request-rejected", BASE + "/status/" + status))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("detalhe-interno-da-excecao", "errors");
    }

    @Test
    @WithMockUser
    void deve_responder_request_rejected_403_e_nao_forbidden_quando_o_controller_lanca_response_status_exception_403()
            throws Exception {
        // quando: ADR-0004 seção 3, toda ResponseStatusException 4xx sem linha própria é request-rejected; o
        // «forbidden» é só do AccessDeniedException (decisão do gate, Arthur, 2026-12-20)
        MvcResult r = mvc.perform(get(BASE + "/status/403"))

                // então: o status 403 é mantido e o código não é o de papel insuficiente
                .andExpect(problema(403, "request-rejected", BASE + "/status/403"))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("forbidden", "detalhe-interno-da-excecao");
    }

    @ParameterizedTest(name = "status {0}")
    @ValueSource(ints = {404, 409})
    @WithMockUser
    void deve_responder_request_rejected_e_nao_o_codigo_de_dominio_quando_o_controller_lanca_response_status_exception_404_ou_409(
            int status) throws Exception {
        // quando: ADR-0004 seção 3, not-found e conflict são só de NoHandler/NoResource/RecursoNaoEncontrado e de
        // ConflitoException/lock otimista; ResponseStatusException 404/409 é request-rejected (decisão do gate, 2026-12-20)
        MvcResult r = mvc.perform(get(BASE + "/status/" + status))

                // então: o status é mantido e o código não é o de domínio
                .andExpect(problema(status, "request-rejected", BASE + "/status/" + status))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("detalhe-interno-da-excecao", "errors");
    }

    @ParameterizedTest(name = "status {0}")
    @ValueSource(ints = {404, 409})
    @WithMockUser
    void deve_responder_request_rejected_e_nao_o_codigo_de_dominio_quando_o_controller_lanca_error_response_exception_404_ou_409(
            int status) throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/erro-de-resposta/" + status))

                // então: o texto da exceção não chega ao corpo e o código não é o de domínio
                .andExpect(problema(status, "request-rejected", BASE + "/erro-de-resposta/" + status))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("interno-da-excecao", "errors");
    }

    @Test
    @WithMockUser
    void deve_responder_request_rejected_400_sem_errors_quando_a_condicao_de_parametro_nao_e_satisfeita()
            throws Exception {
        // quando: UnsatisfiedServletRequestParameterException, 400 sem campo a corrigir
        MvcResult r = mvc.perform(get(BASE + "/so-com-modo"))

                // então
                .andExpect(problema(400, "request-rejected", BASE + "/so-com-modo"))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("errors");
    }

    @Test
    @WithMockUser
    void deve_usar_o_texto_do_bundle_quando_o_error_response_exception_traz_problem_detail_proprio() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/erro-de-resposta"))

                // então: 422 mantido; o título e o detalhe da exceção não chegam ao corpo
                .andExpect(problema(422, "request-rejected", BASE + "/erro-de-resposta"))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("interno-da-excecao");
    }

    @ParameterizedTest(name = "status {0}")
    @ValueSource(ints = {500, 501, 502, 504})
    @WithMockUser
    void deve_responder_internal_com_o_status_original_quando_o_controller_lanca_um_5xx(int status) throws Exception {
        // quando
        MvcResult r = mvc.perform(get(BASE + "/status/" + status))

                // então: o status não vira 500 e o texto da exceção fica só no log
                .andExpect(problema(status, "internal", BASE + "/status/" + status))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain("detalhe-interno-da-excecao");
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
