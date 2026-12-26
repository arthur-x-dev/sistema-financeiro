package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.in.RefreshCommand;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.TokenReutilizadoException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
 * M-0008, {@code POST /api/v1/auth/refresh} numa fatia {@code @WebMvcTest} com a fundação e a segurança reais e o caso de
 * uso dublado: o cookie que entra, o que sai no corpo e no cookie, e o erro como {@code ProblemDetail}.
 */
@WebMvcTest(controllers = RefreshController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class RefreshWebTest {

    private static final String ROTA = "/api/v1/auth/refresh";
    private static final String ANTIGO = "test-refresh-apresentado";
    private static final String NOVO = "test-refresh-sucessor";
    private static final String ACCESS = "test-access.de-mentira.assinatura";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Refresh refresh;

    private static Cookie cookie(String nome, String valor) {
        return new Cookie(nome, valor);
    }

    private void aceita() {
        when(refresh.refresh(any()))
                .thenReturn(new LoginResult(ACCESS, Duration.ofSeconds(777), NOVO, Duration.ofSeconds(1234)));
    }

    @Test
    void deve_responder_200_com_o_access_no_corpo_e_o_sucessor_so_no_cookie_quando_o_refresh_vale() throws Exception {
        // prova: mesma forma do login, sem corpo no pedido, rota pública · mata: refresh no corpo; rota fora do
        // permitAll; atributo do cookie faltando; Max-Age fixo
        aceita();

        MvcResult r = mvc.perform(post(ROTA).cookie(cookie("fintrack_rt", ANTIGO)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value(ACCESS))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(777))
                .andExpect(jsonPath("$.*", hasSize(3)))
                .andExpect(header().string("Cache-Control", containsStringIgnoringCase("no-store")))
                .andReturn();

        assertThat(r.getResponse().getContentAsString()).doesNotContain(NOVO).doesNotContain(ANTIGO);
        assertThat(r.getResponse().getHeaders("Set-Cookie")).hasSize(1);
        String[] partes = r.getResponse().getHeader("Set-Cookie").split("; ");
        assertThat(partes[0]).isEqualTo("fintrack_rt=" + NOVO);
        assertThat(Arrays.stream(partes).skip(1).filter(p -> !p.startsWith("Expires=")))
                .containsExactlyInAnyOrder("Max-Age=1234", "Secure", "HttpOnly", "SameSite=Strict",
                        "Path=/api/v1/auth");
    }

    @Test
    void deve_entregar_o_cookie_e_o_ip_da_conexao_ao_caso_de_uso_quando_o_pedido_chega() throws Exception {
        // prova: o token vem do cookie e o IP é o da conexão · mata: confiar no X-Forwarded-For; outro cookie
        aceita();
        ArgumentCaptor<RefreshCommand> captor = ArgumentCaptor.forClass(RefreshCommand.class);

        mvc.perform(post(ROTA).cookie(cookie("outro", "test-outro"), cookie("fintrack_rt", ANTIGO))
                .header("X-Forwarded-For", "198.51.100.77")
                .with(pedido -> {
                    pedido.setRemoteAddr("203.0.113.7");
                    return pedido;
                })).andExpect(status().isOk());

        verify(refresh).refresh(captor.capture());
        assertThat(captor.getValue().refreshToken()).isEqualTo(ANTIGO);
        assertThat(captor.getValue().ip()).isEqualTo("203.0.113.7");
    }

    @Test
    void deve_responder_401_unauthenticated_sem_chamar_o_caso_de_uso_quando_o_cookie_falta_ou_vem_vazio()
            throws Exception {
        // prova: falta de credencial é 401, não 400 (ADR-0004, nota da M-0008) · mata: @CookieValue obrigatório
        mvc.perform(post(ROTA)).andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post(ROTA).cookie(cookie("fintrack_rt", "")))
                .andExpect(problema(401, "unauthenticated", ROTA));
        mvc.perform(post(ROTA).cookie(cookie("outro", ANTIGO)))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(refresh);
    }

    @Test
    void deve_responder_401_token_reused_sem_mexer_no_cookie_quando_o_caso_de_uso_detecta_reuso() throws Exception {
        // prova: o código do ADR-0001 e P4 · mata: 401 genérico; 500 por exceção sem mapeamento; apagar o cookie
        when(refresh.refresh(any())).thenThrow(new TokenReutilizadoException());

        mvc.perform(post(ROTA).cookie(cookie("fintrack_rt", ANTIGO)))
                .andExpect(problema(401, "token-reused", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void deve_responder_401_unauthenticated_sem_cookie_quando_o_caso_de_uso_recusa() throws Exception {
        // prova: o contrato da recusa · mata: 403; apagar o cookie (P4)
        when(refresh.refresh(any())).thenThrow(new NaoAutenticadoException());

        mvc.perform(post(ROTA).cookie(cookie("fintrack_rt", ANTIGO)))
                .andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void deve_responder_401_sem_chamar_o_caso_de_uso_quando_um_get_chega_na_rota() throws Exception {
        // prova: público por (método, rota) · mata: permitAll por caminho; GET que rotaciona
        mvc.perform(get(ROTA).cookie(cookie("fintrack_rt", ANTIGO)))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(refresh);
    }
}
