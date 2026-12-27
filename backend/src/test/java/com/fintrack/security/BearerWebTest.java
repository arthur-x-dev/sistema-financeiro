package com.fintrack.security;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.api.LoginController;
import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import exemplo.fundacaohttp.ControladorDeIdentidade;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * M-0029, o cabeçalho {@code Authorization} na cadeia de segurança real, com a porta de autenticação dublada: o que é um
 * bearer, o que sai no 401, o que a rota pública faz com um token e quantas vezes a porta é chamada.
 */
@WebMvcTest(controllers = {ControladorDeContrato.class, LoginController.class})
@Import({FundacaoHttpDoSlice.class, ControladorDeIdentidade.class})
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@TestPropertySource(properties = "fintrack.cors.allowed-origins=https://a.exemplo.test")
@Tag("seguranca")
class BearerWebTest {

    private static final String ROTA = "/api/v1/exemplo/quem-sou";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final String RUIM = "test-bearer.de-mentira.ruim";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    Login login;

    private void valeComo(String... papeis) {
        when(autenticar.authenticate(any())).thenReturn(Optional.empty());
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of(papeis),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    @Test
    void deve_por_o_id_e_os_papeis_no_contexto_chamando_a_porta_uma_vez_quando_o_bearer_vale() throws Exception {
        // prova: nome = id, ROLE_<papel>, uma chamada · mata: filtro registrado duas vezes; nome = token; sem ROLE_
        valeComo("USER", "ADMIN");

        MvcResult r = mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nome").value(ANA.toString()))
                .andExpect(jsonPath("$.autoridades[0]").value("ROLE_ADMIN"))
                .andExpect(jsonPath("$.autoridades[1]").value("ROLE_USER"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn();

        assertThat(r.getRequest().getSession(false)).as("STATELESS").isNull();
        verify(autenticar).authenticate(BOM);
    }

    @Test
    void deve_aceitar_o_esquema_sem_olhar_a_caixa_quando_vem_bearer_minusculo() throws Exception {
        // prova: RFC 7235 · mata: comparar "Bearer " byte a byte (e, com a locale tr, baixar a caixa sem Locale)
        valeComo("USER");

        mvc.perform(get(ROTA).header("Authorization", "BEARER " + BOM)).andExpect(status().isOk());
        mvc.perform(get(ROTA).header("Authorization", "bearer " + BOM)).andExpect(status().isOk());
    }

    @Test
    void deve_responder_401_com_o_desafio_sem_erro_quando_nao_ha_credencial() throws Exception {
        // prova: RFC 6750 3.1 · mata: 401 sem WWW-Authenticate; invalid_token para quem não mandou nada
        mvc.perform(get(ROTA))
                .andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().string("WWW-Authenticate", "Bearer"));
        verifyNoInteractions(autenticar);
    }

    @Test
    void deve_responder_401_invalid_token_sem_dizer_o_motivo_quando_o_bearer_nao_vale() throws Exception {
        // prova: o mesmo corpo para qualquer recusa, sem o token · mata: error_description; detail com o motivo
        valeComo("USER");

        MvcResult r = mvc.perform(get(ROTA).header("Authorization", "Bearer " + RUIM))
                .andExpect(problema(401, "unauthenticated", ROTA))
                .andExpect(header().string("WWW-Authenticate", "Bearer error=\"invalid_token\""))
                .andReturn();

        assertThat(r.getResponse().getContentAsString()).doesNotContain(RUIM).doesNotContain("invalid_token");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Basic dGVzdDp0ZXN0", "Token " + BOM, BOM, "Bearer", "Bearer ", "Bearer" + BOM,
        "Bearer " + BOM + " test", "Bearer " + BOM + ",test"})
    void deve_responder_401_quando_o_cabecalho_nao_e_um_bearer(String cabecalho) throws Exception {
        // prova: só «Bearer <um token>» · mata: cortar os 7 primeiros caracteres sem olhar; pegar o primeiro pedaço
        valeComo("USER");

        mvc.perform(get(ROTA).header("Authorization", cabecalho))
                .andExpect(problema(401, "unauthenticated", ROTA));
    }

    @Test
    void deve_ignorar_o_token_fora_do_cabecalho_quando_vem_na_query_no_cookie_ou_no_corpo() throws Exception {
        // prova: URL e cookie vazam em log e permitem CSRF · mata: aceitar access_token na query, no corpo ou em cookie
        valeComo("USER");

        mvc.perform(get(ROTA).param("access_token", BOM)).andExpect(status().isUnauthorized());
        mvc.perform(get(ROTA).cookie(new Cookie("access_token", BOM))).andExpect(status().isUnauthorized());
        mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_FORM_URLENCODED).content("access_token=" + BOM))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(autenticar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer " + RUIM, "Bearer " + BOM, "Bearer", "Basic dGVzdDp0ZXN0"})
    void deve_ignorar_o_authorization_na_rota_publica(String cabecalho) throws Exception {
        // prova: quem tem um token velho consegue entrar de novo, e nada é lido · mata: 401 no login com bearer
        // vencido; autenticar em rota pública
        when(login.login(any())).thenReturn(Optional.of(new LoginResult("test-access", Duration.ofMinutes(15),
                "test-refresh", Duration.ofDays(14))));

        mvc.perform(post(LOGIN).header("Authorization", cabecalho).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test-ana@exemplo.com\",\"password\":\"test-senha-de-login-12345\"}"))
                .andExpect(status().isOk());
        verifyNoInteractions(autenticar);
    }

    @Test
    void deve_exigir_o_bearer_quando_o_metodo_da_rota_publica_e_outro() throws Exception {
        // prova: público é por (método, rota) · mata: ignorar o bearer por prefixo /auth/**
        valeComo("USER");

        mvc.perform(get(LOGIN).header("Authorization", "Bearer " + RUIM))
                .andExpect(problema(401, "unauthenticated", LOGIN));
        verify(autenticar).authenticate(RUIM);
    }

    @Test
    void deve_aplicar_o_papel_que_a_porta_devolve_quando_a_rota_exige_admin() throws Exception {
        // prova: o papel chega à autorização · mata: autoridade fixa ROLE_USER; sem autoridade
        String admin = "/api/v1/exemplo/so-admin";
        valeComo("USER");
        mvc.perform(get(admin).header("Authorization", "Bearer " + BOM)).andExpect(problema(403, "forbidden", admin));

        valeComo("ADMIN");
        mvc.perform(get(admin).header("Authorization", "Bearer " + BOM)).andExpect(status().isOk());
    }

    @Test
    void deve_responder_500_internal_em_problem_json_quando_a_leitura_do_usuario_falha() throws Exception {
        // prova: erro dentro do filtro segue o catálogo e não vaza · mata: exceção escapando para o /error; 401 que
        // faria o front descartar uma sessão boa
        when(autenticar.authenticate(BOM))
                .thenThrow(new IllegalStateException("SELECT * FROM users falhou em com.fintrack.interno"));

        mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(problema(500, "internal", ROTA));
    }

    static List<RuntimeException> bancoForaDoAr() {
        return List.of(new DataAccessResourceFailureException("test SELECT 1"), new QueryTimeoutException("test"),
                new CannotCreateTransactionException("test"));
    }

    @ParameterizedTest
    @MethodSource("bancoForaDoAr")
    void deve_responder_503_provider_unavailable_quando_o_banco_esta_fora_na_autenticacao(RuntimeException falha)
            throws Exception {
        // prova: M-0009, indisponibilidade é 503, com o código do catálogo, sem o texto da exceção; substitui o D8 da
        // M-0029 · mata: continuar em 500; 401 que faria o front jogar a sessão fora
        when(autenticar.authenticate(BOM)).thenThrow(falha);

        MvcResult r = mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(problema(503, "provider-unavailable", ROTA))
                .andReturn();

        assertThat(r.getResponse().getContentAsString()).doesNotContain("SELECT").doesNotContain(BOM);
    }

    @Test
    void deve_manter_os_cabecalhos_de_cors_no_401_do_bearer_quando_a_origem_e_permitida() throws Exception {
        // prova: o front em outra origem lê o 401 · mata: filtro do bearer antes do CorsFilter
        valeComo("USER");

        mvc.perform(get(ROTA).header("Origin", "https://a.exemplo.test").header("Authorization", "Bearer " + RUIM))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://a.exemplo.test"));
    }

    @Test
    void deve_responder_o_preflight_da_rota_protegida_sem_autenticar() throws Exception {
        // prova: o navegador não manda o token no OPTIONS · mata: exigir bearer no preflight
        mvc.perform(options(ROTA).header("Origin", "https://a.exemplo.test")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://a.exemplo.test"));
        verifyNoInteractions(autenticar);
    }
}
