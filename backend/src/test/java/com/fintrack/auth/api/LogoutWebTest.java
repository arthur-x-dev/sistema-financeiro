package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.Logout;
import com.fintrack.auth.application.port.in.LogoutCommand;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * M-0009, {@code POST /api/v1/auth/logout} numa fatia {@code @WebMvcTest} com a segurança real e os casos de uso
 * dublados: quem entra, o que chega ao caso de uso e o que sai.
 */
@WebMvcTest(controllers = LogoutController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class LogoutWebTest {

    private static final String ROTA = "/api/v1/auth/logout";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final String REFRESH = "test-refresh-apresentado";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID JTI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-ffffffffffff");
    private static final Instant EXPIRA = Instant.parse("2026-01-15T12:15:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    Logout logout;

    private void valeOBearer() {
        when(autenticar.authenticate(any())).thenReturn(Optional.empty());
        when(autenticar.authenticate(BOM))
                .thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"), JTI, EXPIRA)));
    }

    private LogoutCommand comandoRecebido() {
        ArgumentCaptor<LogoutCommand> captura = ArgumentCaptor.forClass(LogoutCommand.class);
        verify(logout).logout(captura.capture());
        return captura.getValue();
    }

    private static void apagouOCookie(MvcResult r) {
        assertThat(r.getResponse().getHeaders("Set-Cookie")).singleElement().asString()
                .startsWith("fintrack_rt=;")
                .contains("Max-Age=0", "Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict")
                .doesNotContain("Domain=");
    }

    @Test
    void deve_responder_204_sem_corpo_apagando_o_cookie_e_levando_ao_caso_de_uso_o_token_e_o_cookie()
            throws Exception {
        // prova: o id, o jti e a validade são os do bearer; o refresh é o do cookie; o cookie sai com os atributos com
        // que nasceu · mata: cookie apagado sem Path (o navegador guarda o antigo); 200 com corpo; jti inventado
        valeOBearer();

        MvcResult r = mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM)
                        .cookie(new Cookie("fintrack_rt", REFRESH)))
                .andExpect(status().isNoContent())
                .andReturn();

        assertThat(r.getResponse().getContentAsString()).isEmpty();
        apagouOCookie(r);
        assertThat(comandoRecebido()).isEqualTo(new LogoutCommand(ANA, JTI, EXPIRA, REFRESH, "127.0.0.1"));
    }

    @Test
    void deve_sair_do_mesmo_jeito_quando_o_cookie_nao_vem() throws Exception {
        // prova: só o bearer basta · mata: 400 ou 401 por falta de cookie
        valeOBearer();

        MvcResult r = mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isNoContent()).andReturn();

        apagouOCookie(r);
        assertThat(comandoRecebido().refreshToken()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "=", "%00", "../..", "null", "{}"})
    void deve_responder_204_quando_o_cookie_e_lixo(String valor) throws Exception {
        // prova: cookie hostil nunca vira erro · mata: decodificar o valor; validar forma no controller
        valeOBearer();

        mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM).cookie(new Cookie("fintrack_rt", valor)))
                .andExpect(status().isNoContent());
        assertThat(comandoRecebido().refreshToken()).isEqualTo(valor.isEmpty() ? null : valor);
    }

    @Test
    void deve_responder_401_sem_tocar_no_cookie_quando_so_o_cookie_vem() throws Exception {
        // prova: ADR-0001 §4 (exige o JWT); sem cabeçalho não há CSRF: o formulário de outro site não apaga o cookie ·
        // mata: rota no permitAll; aceitar o cookie como credencial
        valeOBearer();

        mvc.perform(post(ROTA).cookie(new Cookie("fintrack_rt", REFRESH)))
                .andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post(ROTA).header("Authorization", "Bearer test-bearer.de-mentira.ruim")
                        .cookie(new Cookie("fintrack_rt", REFRESH)))
                .andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
        verifyNoInteractions(logout);
    }

    @Test
    void deve_responder_503_sem_apagar_o_cookie_quando_a_revogacao_nao_foi_gravada() throws Exception {
        // prova: nunca dizer que saiu sem ter revogado; o cookie fica para a nova tentativa · mata: apagar o cookie
        // antes do caso de uso; 204 ou 500 na indisponibilidade
        valeOBearer();
        doThrow(new ServicoIndisponivelException(new IllegalStateException("test SQL interno")))
                .when(logout).logout(any());

        MvcResult r = mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM)
                        .cookie(new Cookie("fintrack_rt", REFRESH)))
                .andExpect(problema(503, "provider-unavailable", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn();

        assertThat(r.getResponse().getContentAsString()).doesNotContain("SQL").doesNotContain(REFRESH);
    }

    @Test
    void deve_nao_sair_por_get_quando_alguem_segue_um_link() throws Exception {
        // prova: só POST muda estado · mata: @RequestMapping sem método
        valeOBearer();

        mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(problema(405, "method-not-allowed", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
        verifyNoInteractions(logout);
    }
}
