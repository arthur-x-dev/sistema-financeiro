package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.DeleteOwnAccount;
import com.fintrack.auth.application.port.in.DeleteOwnAccountCommand;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.ProblemaMatchers;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0015, {@code DELETE /api/v1/users/me} na fatia: o 202, o cookie apagado e os erros. */
@WebMvcTest(controllers = ExclusaoDeContaController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class ExclusaoDeContaWebTest {

    private static final String ROTA = "/api/v1/users/me";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final String SENHA = "test-senha-atual-de-teste-1";
    private static final String CORPO = "{\"currentPassword\":\"" + SENHA + "\"}";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    DeleteOwnAccount exclusao;

    private void anaEntrou() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    private static MockHttpServletRequestBuilder excluir(String corpo) {
        return delete(ROTA).header("Authorization", "Bearer " + BOM).contentType("application/json").content(corpo);
    }

    @Test
    void deve_responder_202_sem_corpo_apagando_o_cookie_da_sessao() throws Exception {
        // prova: contrato do ADR-0001 e o navegador sai · mata: 200 ou 204; cookie mantido ou com outros atributos;
        // id vindo de fora do Principal
        anaEntrou();

        MvcResult r = mvc.perform(excluir(CORPO)).andExpect(status().isAccepted()).andReturn();

        assertThat(r.getResponse().getContentAsString()).isEmpty();
        assertThat(r.getResponse().getHeaders("Set-Cookie")).singleElement().asString()
                .startsWith("fintrack_rt=;")
                .contains("Max-Age=0", "Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict");
        verify(exclusao).delete(new DeleteOwnAccountCommand(ANA, SENHA, "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{}|currentPassword",
            "{\"currentPassword\":null}|currentPassword",
            "{\"currentPassword\":\"\"}|currentPassword",
            "{\"currentPassword\":\"test-x\",\"userId\":\"x\"}|userId"})
    void deve_recusar_o_corpo_sem_a_senha_ou_com_campo_a_mais_sem_chamar_nada(String corpo, String campo)
            throws Exception {
        // prova: a senha é obrigatória (M5) · mata: sem validação; campo desconhecido ignorado
        anaEntrou();

        MvcResult r = mvc.perform(excluir(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly(campo);
        verifyNoInteractions(exclusao);
    }

    @Test
    void deve_responder_400_no_campo_da_senha_sem_apagar_o_cookie_quando_ela_esta_errada() throws Exception {
        // prova: erro de digitação não desloga · mata: 401 ou 403; cookie apagado antes do caso de uso
        anaEntrou();
        doThrow(new SenhaAtualIncorretaException()).when(exclusao).delete(any());

        MvcResult r = mvc.perform(excluir(CORPO)).andExpect(problema(400, "validation", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie")).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly("currentPassword");
        assertThat(r.getResponse().getContentAsString()).doesNotContain(SENHA);
    }

    @Test
    void deve_responder_409_e_429_com_Retry_After_sem_apagar_o_cookie() throws Exception {
        // prova: último ADMIN e limite no catálogo · mata: 500; cookie apagado na recusa
        anaEntrou();
        doThrow(new ConflitoException()).when(exclusao).delete(any());
        mvc.perform(excluir(CORPO)).andExpect(problema(409, "conflict", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));

        doThrow(new LimiteExcedidoException(Duration.ofSeconds(60))).when(exclusao).delete(any());
        mvc.perform(excluir(CORPO)).andExpect(problema(429, "rate-limited", ROTA))
                .andExpect(header().string("Retry-After", "60"));
    }

    @Test
    void deve_responder_401_sem_bearer_sem_chamar_nada() throws Exception {
        // prova: rota protegida · mata: DELETE no permitAll
        mvc.perform(delete(ROTA).contentType("application/json").content(CORPO))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(exclusao);
    }
}
