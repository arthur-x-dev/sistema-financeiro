package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.ForgotPasswordCommand;
import com.fintrack.auth.application.port.in.RequestPasswordReset;
import com.fintrack.auth.application.port.in.ResetPassword;
import com.fintrack.auth.application.port.in.ResetPasswordCommand;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.TokenDeRedefinicaoInvalidoException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.ProblemaMatchers;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * M-0011, {@code POST /api/v1/auth/password/forgot} e {@code .../reset} numa fatia {@code @WebMvcTest} com a fundação e a
 * segurança reais e os casos de uso dublados.
 */
@WebMvcTest(controllers = PasswordResetController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class RedefinicaoDeSenhaWebTest {

    private static final String ESQUECI = "/api/v1/auth/password/forgot";
    private static final String REDEFINIR = "/api/v1/auth/password/reset";
    private static final String TOKEN = "test-token-de-redefinicao";
    private static final String SENHA = "test-senha-nova-de-teste-123";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    RequestPasswordReset pedido;

    @MockitoBean
    ResetPassword redefinicao;

    private static MockHttpServletRequestBuilder json(String rota, String corpo) {
        return post(rota).contentType("application/json").content(corpo)
                .header("X-Forwarded-For", "198.51.100.77")
                .with(p -> {
                    p.setRemoteAddr("203.0.113.7");
                    return p;
                });
    }

    private static String reset(String token, String senha) {
        return "{\"token\":\"" + token + "\",\"password\":\"" + senha + "\"}";
    }

    @Test
    void deve_responder_202_sem_corpo_e_entregar_email_e_ip_da_conexao_quando_o_pedido_e_valido() throws Exception {
        // prova: rota pública, nada no corpo · mata: fora do permitAll; corpo que conta algo; X-Forwarded-For
        ArgumentCaptor<ForgotPasswordCommand> captor = ArgumentCaptor.forClass(ForgotPasswordCommand.class);

        mvc.perform(json(ESQUECI, "{\"email\":\"test-ana@exemplo.com\"}"))
                .andExpect(status().isAccepted())
                .andExpect(content().string(""))
                .andExpect(header().doesNotExist("Set-Cookie"));

        verify(pedido).request(captor.capture());
        assertThat(captor.getValue().email()).isEqualTo("test-ana@exemplo.com");
        assertThat(captor.getValue().ip()).isEqualTo("203.0.113.7");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{} | email",
        "{\"email\":\"\"} | email",
        "{\"email\":\"sem-arroba\"} | email",
        "{\"email\":\"test-ana@exemplo.com\",\"userId\":\"x\"} | userId"})
    void deve_responder_400_sem_chamar_o_caso_de_uso_quando_o_pedido_e_invalido(String corpo, String campo)
            throws Exception {
        // prova: o inválido não gasta limite nem gera tarefa · mata: sem @Valid; campo desconhecido aceito
        MvcResult r = mvc.perform(json(ESQUECI, corpo)).andExpect(problema(400, "validation", ESQUECI)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).contains(campo);
        verifyNoInteractions(pedido);
    }

    @Test
    void deve_responder_429_com_retry_after_quando_o_limite_estoura() throws Exception {
        // prova: o contrato do limite · mata: 202 engolindo o limite; sem o cabeçalho
        doThrow(new LimiteExcedidoException(Duration.ofSeconds(1200))).when(pedido).request(any());

        mvc.perform(json(ESQUECI, "{\"email\":\"test-ana@exemplo.com\"}"))
                .andExpect(problema(429, "rate-limited", ESQUECI))
                .andExpect(header().string("Retry-After", "1200"));
    }

    @Test
    void deve_responder_204_sem_corpo_nem_cookie_e_entregar_o_comando_quando_a_redefinicao_vale() throws Exception {
        // prova: não abre sessão nem devolve token · mata: login automático; token ou senha no corpo
        ArgumentCaptor<ResetPasswordCommand> captor = ArgumentCaptor.forClass(ResetPasswordCommand.class);

        mvc.perform(json(REDEFINIR, reset(TOKEN, SENHA)))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().doesNotExist("Set-Cookie"));

        verify(redefinicao).reset(captor.capture());
        assertThat(captor.getValue().token()).isEqualTo(TOKEN);
        assertThat(captor.getValue().password()).isEqualTo(SENHA);
        assertThat(captor.getValue().ip()).isEqualTo("203.0.113.7");
    }

    @ParameterizedTest
    @CsvSource({"12", "128"})
    void deve_aceitar_a_senha_nos_limites_da_politica_do_cadastro(int tamanho) throws Exception {
        // prova: 12 a 128, como no cadastro · mata: fronteira trocada; regra de composição
        mvc.perform(json(REDEFINIR, reset(TOKEN, "t".repeat(tamanho)))).andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @CsvSource({"test-token, 11, password", "test-token, 129, password", "'', 20, token"})
    void deve_responder_400_no_campo_quando_a_senha_ou_o_token_fogem_dos_limites(String token, int tamanho,
            String campo) throws Exception {
        // prova: a política é cobrada antes de gastar o token · mata: senha curta aceita; token vazio até o banco
        MvcResult r = mvc.perform(json(REDEFINIR, reset(token, "t".repeat(tamanho))))
                .andExpect(problema(400, "validation", REDEFINIR)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).contains(campo);
        verifyNoInteractions(redefinicao);
    }

    @Test
    void deve_responder_400_quando_o_token_passa_de_128_ou_falta_a_senha() throws Exception {
        // prova: entrada com teto · mata: token sem @Size; password sem @NotNull
        mvc.perform(json(REDEFINIR, reset("t".repeat(129), SENHA))).andExpect(problema(400, "validation", REDEFINIR));
        mvc.perform(json(REDEFINIR, "{\"token\":\"" + TOKEN + "\"}"))
                .andExpect(problema(400, "validation", REDEFINIR));

        verifyNoInteractions(redefinicao);
    }

    @Test
    void deve_responder_400_no_campo_token_sem_devolver_o_token_quando_ele_nao_vale() throws Exception {
        // prova: um motivo só, sem eco · mata: 500 sem mapeamento; 401 ou 404; token no detalhe
        doThrow(new TokenDeRedefinicaoInvalidoException()).when(redefinicao).reset(any());

        MvcResult r = mvc.perform(json(REDEFINIR, reset(TOKEN, SENHA)))
                .andExpect(problema(400, "validation", REDEFINIR)).andReturn();

        String corpo = r.getResponse().getContentAsString();
        assertThat(ProblemaMatchers.campos(corpo)).containsExactly("token");
        assertThat(corpo).contains(Mensagens.ptBr("validation.reset-token")).doesNotContain(TOKEN)
                .doesNotContain(SENHA);
    }

    @Test
    void deve_exigir_autenticacao_quando_um_get_chega_nas_rotas() throws Exception {
        // prova: público por (método, rota) · mata: permitAll por prefixo
        mvc.perform(get(ESQUECI)).andExpect(problema(401, "unauthenticated", ESQUECI));
        mvc.perform(get(REDEFINIR)).andExpect(problema(401, "unauthenticated", REDEFINIR));

        verifyNoInteractions(pedido, redefinicao);
    }
}
