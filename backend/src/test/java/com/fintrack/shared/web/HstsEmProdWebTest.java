package com.fintrack.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

/** HSTS só no perfil {@code prod} (ADR-0002 4.2 «Headers»; ADR-0003 regra 19): ≥ 1 ano, só sobre HTTPS. */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@ActiveProfiles("prod")
@Tag("seguranca")
class HstsEmProdWebTest {

    @Autowired
    MockMvc mvc;

    @Test
    @WithMockUser
    void deve_mandar_hsts_de_pelo_menos_um_ano_quando_o_perfil_e_prod_e_a_requisicao_e_https() throws Exception {
        // quando
        String hsts = mvc.perform(get("/api/v1/exemplo/ok").secure(true)).andReturn().getResponse()
                .getHeader("Strict-Transport-Security");

        // então
        assertThat(hsts).isNotNull();
        Matcher m = Pattern.compile("max-age=(\\d+)").matcher(hsts);
        assertThat(m.find()).as(hsts).isTrue();
        assertThat(Long.parseLong(m.group(1))).isGreaterThanOrEqualTo(31_536_000L);
    }

    @Test
    @WithMockUser
    void deve_mandar_hsts_tambem_na_resposta_de_erro_quando_o_perfil_e_prod() throws Exception {
        assertThat(mvc.perform(get("/api/v1/exemplo/nao-existe").secure(true)).andReturn().getResponse()
                .getHeader("Strict-Transport-Security")).isNotNull();
    }
}
