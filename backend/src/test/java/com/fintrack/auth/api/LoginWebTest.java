package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.LoginCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.ProblemaMatchers;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * M-0007, {@code POST /api/v1/auth/login} numa fatia {@code @WebMvcTest} com a fundação e a segurança reais e o caso de
 * uso dublado: o que sai no corpo, o que sai no cookie, o erro como {@code ProblemDetail} e que a rota é pública só por
 * POST.
 */
@WebMvcTest(controllers = LoginController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class LoginWebTest {

    private static final String ROTA = "/api/v1/auth/login";
    private static final String EMAIL = "test-ana@exemplo.com";
    private static final String SENHA = "test-senha-de-login-12345";
    private static final String ACCESS = "test-access.de-mentira.assinatura";
    private static final String REFRESH = "test-refresh-opaco-de-mentira";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Login login;

    private static Map<String, Object> corpo(String email, String senha) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("email", email);
        c.put("password", senha);
        return c;
    }

    private void aceita(Duration access, Duration refresh) {
        when(login.login(any())).thenReturn(Optional.of(new LoginResult(ACCESS, access, REFRESH, refresh)));
    }

    private MvcResult entrar(Map<String, Object> c) throws Exception {
        return mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).content(Cadastros.json(c))).andReturn();
    }

    @Test
    void deve_responder_200_com_o_access_token_no_corpo_e_sem_o_refresh_quando_o_login_vale() throws Exception {
        // prova: forma do corpo; o refresh nunca no corpo · mata: campo a mais; refresh no corpo; expiresIn fixo
        aceita(Duration.ofSeconds(777), Duration.ofSeconds(1234));

        MvcResult r = mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON)
                        .content(Cadastros.json(corpo(EMAIL, SENHA))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("application/json")))
                .andExpect(jsonPath("$.accessToken").value(ACCESS))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(777))
                .andExpect(jsonPath("$.*", hasSize(3)))
                .andExpect(header().string("Cache-Control", containsStringIgnoringCase("no-store")))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain(REFRESH);
    }

    @Test
    void deve_por_o_refresh_no_cookie_fintrack_rt_com_os_atributos_do_adr_quando_o_login_vale() throws Exception {
        // prova: HttpOnly; Secure; SameSite=Strict; Path; Max-Age do caso de uso; sem Domain · mata: atributo faltando
        aceita(Duration.ofSeconds(777), Duration.ofSeconds(1234));

        MvcResult r = entrar(corpo(EMAIL, SENHA));

        assertThat(r.getResponse().getHeaders("Set-Cookie")).hasSize(1);
        String[] partes = r.getResponse().getHeader("Set-Cookie").split("; ");
        assertThat(partes[0]).isEqualTo("fintrack_rt=" + REFRESH);
        assertThat(Arrays.stream(partes).skip(1).filter(p -> !p.startsWith("Expires=")))
                .containsExactlyInAnyOrder("Max-Age=1234", "Secure", "HttpOnly", "SameSite=Strict",
                        "Path=/api/v1/auth");
    }

    @Test
    void deve_entregar_email_senha_e_o_ip_da_conexao_ao_caso_de_uso_quando_o_pedido_chega() throws Exception {
        // prova: o IP é o da conexão · mata: confiar no X-Forwarded-For
        aceita(Duration.ofMinutes(15), Duration.ofDays(14));
        ArgumentCaptor<LoginCommand> captor = ArgumentCaptor.forClass(LoginCommand.class);

        mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).header("X-Forwarded-For", "198.51.100.77")
                .with(pedido -> {
                    pedido.setRemoteAddr("203.0.113.7");
                    return pedido;
                })
                .content(Cadastros.json(corpo(EMAIL, SENHA)))).andExpect(status().isOk());

        verify(login).login(captor.capture());
        assertThat(captor.getValue().email()).isEqualTo(EMAIL);
        assertThat(captor.getValue().password()).isEqualTo(SENHA);
        assertThat(captor.getValue().ip()).isEqualTo("203.0.113.7");
    }

    @Test
    void deve_responder_401_unauthenticated_sem_cookie_quando_as_credenciais_nao_conferem() throws Exception {
        // prova: o contrato da recusa · mata: 403, 404 ou 200 vazio; cookie na recusa
        when(login.login(any())).thenReturn(Optional.empty());

        mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).content(Cadastros.json(corpo(EMAIL, SENHA))))
                .andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void deve_aceitar_senha_curta_e_de_128_caracteres_e_deixar_o_caso_de_uso_recusar() throws Exception {
        // prova: o login não aplica a política de senha do cadastro · mata: @Size(min=12) no login; máximo 127
        when(login.login(any())).thenReturn(Optional.empty());

        for (String senha : new String[] {"x", "t".repeat(128)}) {
            assertThat(entrar(corpo(EMAIL, senha)).getResponse().getStatus()).isEqualTo(401);
        }
    }

    static Stream<Arguments> corposInvalidos() {
        Map<String, Object> semEmail = corpo(EMAIL, SENHA);
        semEmail.remove("email");
        Map<String, Object> semSenha = corpo(EMAIL, SENHA);
        semSenha.remove("password");
        Map<String, Object> aMais = corpo(EMAIL, SENHA);
        aMais.put("roles", "ADMIN");
        return Stream.of(
                Arguments.of("sem e-mail", semEmail, "email"),
                Arguments.of("e-mail em branco", corpo("  ", SENHA), "email"),
                Arguments.of("e-mail enorme", corpo("t".repeat(250) + "@exemplo.com", SENHA), "email"),
                Arguments.of("sem senha", semSenha, "password"),
                Arguments.of("senha em branco", corpo(EMAIL, ""), "password"),
                Arguments.of("senha de 129", corpo(EMAIL, "t".repeat(129)), "password"),
                Arguments.of("campo a mais", aMais, "roles"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposInvalidos")
    void deve_responder_400_validation_sem_chamar_o_caso_de_uso_quando_o_corpo_e_invalido(String caso,
            Map<String, Object> c, String campo) throws Exception {
        // prova: limites (o Argon2 não recebe entrada sem teto) e mass assignment · mata: validação ausente
        mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).content(Cadastros.json(c)))
                .andExpect(problema(400, "validation", ROTA))
                .andExpect(r -> assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString()))
                        .containsOnly(campo));
        verifyNoInteractions(login);
    }

    @Test
    void deve_responder_401_quando_um_get_chega_na_rota_do_login() throws Exception {
        // prova: público por (método, rota) · mata: permitAll por caminho
        mvc.perform(get(ROTA)).andExpect(problema(401, "unauthenticated", ROTA));
    }

    @Test
    void deve_omitir_email_senha_e_token_no_toString_dos_dtos_da_rota() {
        // prova: nada sensível vai a log por engano · mata: o toString padrão do record
        assertThat(new LoginRequest(EMAIL, SENHA).toString()).doesNotContain(EMAIL).doesNotContain(SENHA);
        assertThat(new LoginResponse(ACCESS, "Bearer", 900).toString()).doesNotContain(ACCESS);
    }
}
