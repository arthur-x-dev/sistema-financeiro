package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.ChangeOwnPassword;
import com.fintrack.auth.application.port.in.ChangeOwnPasswordCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.ProblemaMatchers;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0012, {@code PUT /api/v1/users/me/password} na fatia: a política, os erros e a sessão nova na resposta. */
@WebMvcTest(controllers = ChangePasswordController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class TrocaDeSenhaWebTest {

    private static final String ROTA = "/api/v1/users/me/password";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final String ATUAL = "test-senha-atual-de-teste-1";
    private static final String NOVA = "test-senha-nova-de-teste-123";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    ChangeOwnPassword troca;

    private void anaEntrou() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(troca.change(any())).thenReturn(new LoginResult("test-access-novo", Duration.ofMinutes(15),
                "test-refresh-novo", Duration.ofDays(14)));
    }

    private static MockHttpServletRequestBuilder trocar(String corpo) {
        return put(ROTA).header("Authorization", "Bearer " + BOM).contentType("application/json").content(corpo);
    }

    private static String corpo(String atual, String nova) {
        return "{\"currentPassword\":\"" + atual + "\",\"newPassword\":\"" + nova + "\"}";
    }

    @Test
    void deve_responder_200_com_a_sessao_nova_no_corpo_e_no_cookie_quando_troca() throws Exception {
        // prova: a sessão atual continua, renovada · mata: 204 sem sessão; refresh no corpo; cookie sem os atributos
        anaEntrou();

        MvcResult r = mvc.perform(trocar(corpo(ATUAL, NOVA))).andExpect(status().isOk()).andReturn();

        Map<String, Object> resposta = JsonPath.read(r.getResponse().getContentAsString(), "$");
        assertThat(resposta).containsOnlyKeys("accessToken", "tokenType", "expiresIn")
                .containsEntry("accessToken", "test-access-novo").containsEntry("tokenType", "Bearer")
                .containsEntry("expiresIn", 900);
        assertThat(r.getResponse().getHeaders("Set-Cookie")).singleElement().asString()
                .startsWith("fintrack_rt=test-refresh-novo;")
                .contains("Max-Age=1209600", "Path=/api/v1/auth", "HttpOnly", "Secure", "SameSite=Strict")
                .doesNotContain("Domain=");
        ArgumentCaptor<ChangeOwnPasswordCommand> comando = ArgumentCaptor.forClass(ChangeOwnPasswordCommand.class);
        verify(troca).change(comando.capture());
        assertThat(comando.getValue()).isEqualTo(new ChangeOwnPasswordCommand(ANA, ATUAL, NOVA, "127.0.0.1"));
    }

    static Stream<Arguments> invalidos() {
        return Stream.of(
                Arguments.of("{\"newPassword\":\"" + NOVA + "\"}", "currentPassword"),
                Arguments.of("{\"currentPassword\":null,\"newPassword\":\"" + NOVA + "\"}", "currentPassword"),
                Arguments.of(corpo("", NOVA), "currentPassword"),
                Arguments.of(corpo("a".repeat(129), NOVA), "currentPassword"),
                Arguments.of("{\"currentPassword\":\"" + ATUAL + "\"}", "newPassword"),
                Arguments.of("{\"currentPassword\":\"" + ATUAL + "\",\"newPassword\":null}", "newPassword"),
                Arguments.of(corpo(ATUAL, "test-senha1"), "newPassword"),
                Arguments.of(corpo(ATUAL, "a".repeat(129)), "newPassword"),
                Arguments.of(corpo(ATUAL, ATUAL), "newPassword"),
                Arguments.of("{\"currentPassword\":\"" + ATUAL + "\",\"newPassword\":\"" + NOVA
                        + "\",\"userId\":\"x\"}", "userId"));
    }

    @ParameterizedTest
    @MethodSource("invalidos")
    void deve_recusar_o_corpo_fora_da_politica_sem_chamar_o_caso_de_uso(String corpo, String campo) throws Exception {
        // prova: política do cadastro (12 a 128), nova diferente da atual, M5 · mata: sem validação; 11 aceita
        anaEntrou();

        MvcResult r = mvc.perform(trocar(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly(campo);
        assertThat(r.getResponse().getContentAsString()).doesNotContain(ATUAL).doesNotContain(NOVA);
        verifyNoInteractions(troca);
    }

    @ParameterizedTest
    @ValueSource(ints = {12, 128})
    void deve_aceitar_a_senha_nova_nas_bordas_da_politica(int tamanho) throws Exception {
        // prova: fronteiras exatas · mata: min 13 ou max 127
        anaEntrou();

        mvc.perform(trocar(corpo("x", "a".repeat(tamanho)))).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{\"currentPassword\":", "\"texto\""})
    void deve_recusar_o_corpo_que_nao_e_objeto(String corpo) throws Exception {
        // prova: JSON hostil é 400 · mata: NPE virando 500
        anaEntrou();

        mvc.perform(trocar(corpo)).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(troca);
    }

    @Test
    void deve_responder_400_no_campo_da_senha_atual_e_sem_cookie_quando_ela_esta_errada() throws Exception {
        // prova: o front não confunde com sessão vencida · mata: 401 (o interceptor renovaria ou sairia); 403; 500
        anaEntrou();
        when(troca.change(any())).thenThrow(new SenhaAtualIncorretaException());

        MvcResult r = mvc.perform(trocar(corpo(ATUAL, NOVA))).andExpect(problema(400, "validation", ROTA))
                .andExpect(header().doesNotExist("Set-Cookie")).andReturn();

        String resposta = r.getResponse().getContentAsString();
        assertThat(ProblemaMatchers.campos(resposta)).containsExactly("currentPassword");
        assertThat((String) JsonPath.read(resposta, "$.errors[0].message"))
                .isEqualTo(Mensagens.ptBr("validation.senha-atual"));
        assertThat(resposta).doesNotContain(ATUAL).doesNotContain(NOVA);
    }

    @Test
    void deve_responder_429_com_Retry_After_quando_as_tentativas_estao_bloqueadas() throws Exception {
        // prova: contrato do limite · mata: 400 no bloqueio
        anaEntrou();
        when(troca.change(any())).thenThrow(new LimiteExcedidoException(Duration.ofSeconds(60)));

        mvc.perform(trocar(corpo(ATUAL, NOVA))).andExpect(problema(429, "rate-limited", ROTA))
                .andExpect(header().string("Retry-After", "60"));
    }

    @Test
    void deve_responder_401_sem_bearer_sem_chamar_nada() throws Exception {
        // prova: rota protegida · mata: PUT no permitAll
        mvc.perform(put(ROTA).contentType("application/json").content(corpo(ATUAL, NOVA)))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(troca);
    }
}
