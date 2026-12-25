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
import com.fintrack.shared.problem.LimiteExcedidoException;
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

    static Stream<Arguments> senhasSemPolitica() {
        return Stream.of(
                Arguments.of("senha só de 12 espaços", " ".repeat(12)),
                Arguments.of("senha com espaços nas pontas", "  test-senha-com-pontas  "));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("senhasSemPolitica")
    void deve_entregar_a_senha_como_veio_quando_o_cadastro_a_aceitaria(String caso, String senha) throws Exception {
        // prova: quem se cadastrou entra; o login não recusa senha em branco nem apara · mata: @NotBlank na senha;
        // strip da senha antes do caso de uso
        aceita(Duration.ofMinutes(15), Duration.ofDays(14));
        ArgumentCaptor<LoginCommand> captor = ArgumentCaptor.forClass(LoginCommand.class);

        assertThat(entrar(corpo(EMAIL, senha)).getResponse().getStatus()).isEqualTo(200);

        verify(login).login(captor.capture());
        assertThat(captor.getValue().password()).isEqualTo(senha);
    }

    /** E-mail bem formado com exatamente o tamanho pedido (o mesmo desenho do {@code CadastroWebTest}). */
    private static String emailDe(int tamanho) {
        String local = "a".repeat(64);
        String rotulo = "b".repeat(63);
        int restante = tamanho - local.length() - 1 - 2 * (rotulo.length() + 1) - ".com".length();
        return local + "@" + rotulo + "." + rotulo + "." + "c".repeat(restante) + ".com";
    }

    @Test
    void deve_levar_ao_caso_de_uso_o_email_bem_formado_de_254_caracteres() throws Exception {
        // prova: o limite do e-mail é 254, inclusive · mata: máximo de 253 (ou o do @Email no lugar do @Size)
        when(login.login(any())).thenReturn(Optional.empty());

        assertThat(emailDe(254)).hasSize(254);
        assertThat(entrar(corpo(emailDe(254), SENHA)).getResponse().getStatus()).isEqualTo(401);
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
                // bem formado: só o @Size recusa (com o @Email, um local de 250 caracteres já cairia pelo formato)
                Arguments.of("e-mail de 255", corpo(emailDe(255), SENHA), "email"),
                Arguments.of("e-mail sem arroba", corpo("test-sem-arroba", SENHA), "email"),
                Arguments.of("e-mail com U+0000 antes da arroba", corpo("test-ana\0@exemplo.com", SENHA), "email"),
                Arguments.of("e-mail com U+0000 no domínio", corpo("test-ana@exem\0plo.com", SENHA), "email"),
                Arguments.of("sem senha", semSenha, "password"),
                Arguments.of("senha vazia", corpo(EMAIL, ""), "password"),
                Arguments.of("senha nula", corpo(EMAIL, null), "password"),
                Arguments.of("senha de 129", corpo(EMAIL, "t".repeat(129)), "password"),
                Arguments.of("campo a mais", aMais, "roles"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposInvalidos")
    void deve_responder_400_validation_sem_chamar_o_caso_de_uso_quando_o_corpo_e_invalido(String caso,
            Map<String, Object> c, String campo) throws Exception {
        // prova: limites (o Argon2 não recebe entrada sem teto), formato do e-mail (o U+0000 não chega ao banco) e mass
        // assignment · mata: validação ausente; LoginRequest sem @Email; sem @Size no e-mail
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
        // prova: nada sensível vai a log por engano, e a linha ainda diz o que é · mata: o toString padrão do record;
        // toString vazio
        assertThat(new LoginRequest(EMAIL, SENHA).toString()).startsWith("LoginRequest").doesNotContain(EMAIL)
                .doesNotContain(SENHA);
        assertThat(new LoginResponse(ACCESS, "Bearer", 900).toString()).startsWith("LoginResponse")
                .contains("expiresIn=900").doesNotContain(ACCESS);
    }

    @Test
    void deve_responder_429_com_retry_after_sem_cookie_quando_o_caso_de_uso_recusa_por_limite() throws Exception {
        // prova: M-0010, o 429 da rota · mata: capturar a exceção e virar 401 ou 500; segundos para baixo
        when(login.login(any())).thenThrow(new LimiteExcedidoException(Duration.ofMillis(119_001)));

        mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).content(Cadastros.json(corpo(EMAIL, SENHA))))
                .andExpect(problema(429, "rate-limited", ROTA))
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }
}
