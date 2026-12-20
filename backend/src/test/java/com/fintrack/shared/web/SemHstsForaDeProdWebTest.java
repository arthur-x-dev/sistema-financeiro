package com.fintrack.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Fora de {@code prod} não há HSTS: o navegador do desenvolvedor não pode ficar preso em HTTPS de {@code localhost}. */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@ActiveProfiles("dev")
@Tag("seguranca")
class SemHstsForaDeProdWebTest {

    @Autowired
    MockMvc mvc;

    @Test
    @WithMockUser
    void deve_omitir_hsts_quando_o_perfil_e_dev_mesmo_em_https() throws Exception {
        assertThat(mvc.perform(get("/api/v1/exemplo/ok").secure(true)).andReturn().getResponse()
                .getHeader("Strict-Transport-Security")).isNull();
    }
}
