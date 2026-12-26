package com.fintrack.shared.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * CORS «por env, lista vazia por padrão» (fase-1 M-0004; ADR-0003 regra 6): a lista vem de
 * {@code fintrack.cors.allowed-origins} (variável {@code FINTRACK_CORS_ALLOWED_ORIGINS}), separada por vírgula.
 * Origem fora da lista nunca recebe {@code Access-Control-Allow-Origin}; a dentro da lista recebe o valor EXATO
 * (nunca {@code *}, que não vale com credenciais). Aqui a lista tem duas origens; o caso «lista vazia» é de
 * {@code CorsFechadoE2E}, no contexto real e também com o perfil {@code dev}.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@TestPropertySource(properties =
        "fintrack.cors.allowed-origins=https://a.exemplo.test,https://b.exemplo.test")
@Tag("seguranca")
class CorsPorAmbienteWebTest {

    private static final String ROTA = "/api/v1/exemplo/itens";

    @Autowired
    MockMvc mvc;

    @Test
    void deve_liberar_o_preflight_com_a_origem_exata_quando_ela_esta_na_lista() throws Exception {
        // quando
        mvc.perform(options(ROTA).header("Origin", "https://b.exemplo.test")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,x-correlation-id"))

                // então
                .andExpect(header().string("Access-Control-Allow-Origin", "https://b.exemplo.test"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
                .andExpect(header().string("Vary", org.hamcrest.Matchers.containsString("Origin")))
                .andExpect(header().string("Access-Control-Allow-Methods", org.hamcrest.Matchers.containsString("POST")))
                .andExpect(header().string("Access-Control-Allow-Headers",
                        org.hamcrest.Matchers.containsStringIgnoringCase("authorization")));
    }

    @Test
    @WithMockUser
    void deve_expor_correlation_id_e_retry_after_quando_a_origem_esta_na_lista() throws Exception {
        // quando
        MvcResult r = mvc.perform(get("/api/v1/exemplo/ok").header("Origin", "https://a.exemplo.test")).andReturn();

        // então: o front lê o X-Correlation-Id e o Retry-After do 429 (cabeçalhos fora da lista simples do CORS)
        assertThat(r.getResponse().getHeader("Access-Control-Allow-Origin")).isEqualTo("https://a.exemplo.test");
        assertThat(r.getResponse().getHeader("Access-Control-Expose-Headers")).containsIgnoringCase("X-Correlation-Id")
                .containsIgnoringCase("Retry-After");
    }

    @Test
    @WithMockUser
    void deve_permitir_o_If_Match_e_expor_a_ETag_quando_a_origem_esta_na_lista() throws Exception {
        // prova (M-0012): o lock otimista funciona entre origens · mata: If-Match fora dos cabeçalhos aceitos; ETag não
        // exposta
        mvc.perform(options(ROTA).header("Origin", "https://a.exemplo.test")
                .header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "authorization,content-type,if-match"))
                .andExpect(header().string("Access-Control-Allow-Headers",
                        org.hamcrest.Matchers.containsStringIgnoringCase("if-match")));

        MvcResult r = mvc.perform(get("/api/v1/exemplo/ok").header("Origin", "https://a.exemplo.test")).andReturn();

        assertThat(r.getResponse().getHeader("Access-Control-Expose-Headers")).containsIgnoringCase("ETag");
    }

    @Test
    void deve_negar_o_preflight_quando_a_origem_nao_esta_na_lista() throws Exception {
        for (String origem : new String[] {
            "https://evil.example", "http://localhost:5173", "null",
            // prefixo/sufixo de uma origem permitida não é a origem permitida
            "https://a.exemplo.test.evil.example", "https://evil-a.exemplo.test", "http://a.exemplo.test"}) {
            MvcResult r = mvc.perform(options(ROTA).header("Origin", origem)
                    .header("Access-Control-Request-Method", "POST")).andReturn();
            assertThat(r.getResponse().getHeader("Access-Control-Allow-Origin")).as("preflight de %s", origem).isNull();
            assertThat(r.getResponse().getHeader("Access-Control-Allow-Credentials")).as("credenciais de %s", origem).isNull();
        }
    }

    @Test
    @WithMockUser
    void deve_negar_a_chamada_simples_quando_a_origem_nao_esta_na_lista() throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/exemplo/ok").header("Origin", "https://evil.example")).andReturn();

        assertThat(r.getResponse().getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(r.getResponse().getHeader("Access-Control-Allow-Credentials")).isNull();
    }
}
