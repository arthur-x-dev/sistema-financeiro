package com.fintrack.users.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.ProblemaMatchers;
import com.fintrack.users.application.port.in.ConsentOverview;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.ConsentState;
import com.fintrack.users.application.port.in.ConsentStatus;
import com.fintrack.users.application.port.in.GrantConsent;
import com.fintrack.users.application.port.in.GrantConsentCommand;
import com.fintrack.users.application.port.in.GrantResult;
import com.fintrack.users.application.port.in.ListConsents;
import com.fintrack.users.application.port.in.RevokeConsent;
import com.fintrack.users.application.port.in.RevokeConsentCommand;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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

/** M-0013, as três rotas de consentimento na fatia: o que entra, o que é recusado e o que chega ao caso de uso. */
@WebMvcTest(controllers = ConsentController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
@Tag("lgpd")
class ConsentimentosWebTest {

    private static final String ROTA = "/api/v1/users/me/consents";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final Instant ANTES = Instant.parse("2026-01-15T12:00:00.123456Z");
    private static final Instant DEPOIS = Instant.parse("2026-01-16T12:00:00Z");
    private static final ConsentState BANCARIO = new ConsentState(ConsentPurpose.BANK_SHARING, ConsentStatus.GRANTED,
            "test-v1", ANTES, null);

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    ListConsents listagem;

    @MockitoBean
    GrantConsent concessao;

    @MockitoBean
    RevokeConsent revogacao;

    private void anaEntrou() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    private static MockHttpServletRequestBuilder conceder(String corpo) {
        return post(ROTA).header("Authorization", "Bearer " + BOM).contentType("application/json")
                .content(corpo.getBytes(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequestBuilder revogar(String finalidade) {
        return delete(URI.create(ROTA + "/" + finalidade)).header("Authorization", "Bearer " + BOM);
    }

    @Test
    void deve_listar_o_que_o_caso_de_uso_deu_omitindo_o_que_nao_existe() throws Exception {
        // prova: forma do contrato, ordem mantida, nulo ausente · mata: null no corpo; mandatory errado; id da linha
        // exposto; usuário que não é o do bearer
        anaEntrou();
        when(listagem.list(ANA)).thenReturn(new ConsentOverview("test-v2", List.of(
                new ConsentState(ConsentPurpose.TERMS, ConsentStatus.GRANTED, "test-v1", ANTES, null),
                new ConsentState(ConsentPurpose.DATA_PROCESSING, ConsentStatus.REVOKED, "test-v1", ANTES, DEPOIS),
                new ConsentState(ConsentPurpose.BANK_SHARING, ConsentStatus.NOT_GRANTED, null, null, null))));

        MvcResult r = mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();

        Map<String, Object> corpo = JsonPath.read(r.getResponse().getContentAsString(), "$");
        assertThat(corpo).containsOnlyKeys("currentPolicyVersion", "consents")
                .containsEntry("currentPolicyVersion", "test-v2");
        assertThat((List<?>) corpo.get("consents")).isEqualTo(List.of(
                Map.of("purpose", "TERMS", "status", "GRANTED", "mandatory", true, "policyVersion", "test-v1",
                        "grantedAt", "2026-01-15T12:00:00.123456Z"),
                Map.of("purpose", "DATA_PROCESSING", "status", "REVOKED", "mandatory", true, "policyVersion",
                        "test-v1", "grantedAt", "2026-01-15T12:00:00.123456Z", "revokedAt", "2026-01-16T12:00:00Z"),
                Map.of("purpose", "BANK_SHARING", "status", "NOT_GRANTED", "mandatory", false)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_responder_201_no_que_nasceu_e_200_no_que_ja_valia(boolean criado) throws Exception {
        // prova: o cliente distingue os dois · mata: sempre 201 ou sempre 200; comando sem o dono, a versão ou o IP
        anaEntrou();
        when(concessao.grant(any())).thenReturn(new GrantResult(BANCARIO, criado));

        MvcResult r = mvc.perform(conceder("{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"test-v1\"}"))
                .andExpect(status().is(criado ? 201 : 200)).andReturn();

        assertThat((Map<?, ?>) JsonPath.read(r.getResponse().getContentAsString(), "$")).isEqualTo(Map.of("purpose",
                "BANK_SHARING", "status", "GRANTED", "mandatory", false, "policyVersion", "test-v1", "grantedAt",
                "2026-01-15T12:00:00.123456Z"));
        ArgumentCaptor<GrantConsentCommand> comando = ArgumentCaptor.forClass(GrantConsentCommand.class);
        verify(concessao).grant(comando.capture());
        assertThat(comando.getValue()).isEqualTo(
                new GrantConsentCommand(ANA, ConsentPurpose.BANK_SHARING, "test-v1", "127.0.0.1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "", "null", "[]", "[{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"test-v1\"}]",
        "\"BANK_SHARING\"", "7", "{\"purpose\":",
        "{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"test-v1\"} lixo", "<xml/>"})
    void deve_recusar_o_corpo_que_nao_e_o_objeto_esperado(String corpo) throws Exception {
        // prova: JSON hostil é 400 · mata: NPE virando 500
        anaEntrou();

        mvc.perform(conceder(corpo)).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(concessao);
    }

    @Test
    void deve_recusar_o_json_aninhado_demais_sem_500() throws Exception {
        // prova: profundidade hostil é 400 · mata: StackOverflowError
        anaEntrou();

        mvc.perform(conceder("{\"purpose\":" + "[".repeat(100_000) + "]".repeat(100_000) + "}"))
                .andExpect(problema(400, "validation", ROTA));
    }

    static Stream<Arguments> camposRuins() {
        String versao = "\"policyVersion\":\"test-v1\"";
        String finalidade = "\"purpose\":\"BANK_SHARING\"";
        Stream<Arguments> daFinalidade = Stream.of("null", "0", "2", "1.5", "true", "[\"TERMS\"]", "{\"a\":1}", "\"\"",
                "\"bank_sharing\"", "\"MARKETING\"", "\" BANK_SHARING\"", "\"BANK_SHARING\\u0000\"")
                .map(v -> Arguments.of("{\"purpose\":" + v + "," + versao + "}", "purpose"));
        Stream<Arguments> daVersao = Stream.of("null", "1", "1.5", "false", "[\"test-v1\"]", "{\"a\":1}", "\"\"",
                "\"   \"", "\"" + "v".repeat(101) + "\"")
                .map(v -> Arguments.of("{" + finalidade + ",\"policyVersion\":" + v + "}", "policyVersion"));
        Stream<Arguments> ausentesEExtras = Stream.of(
                Arguments.of("{" + versao + "}", "purpose"),
                Arguments.of("{" + finalidade + "}", "policyVersion"));
        Stream<Arguments> desconhecidos = Stream.of("userId", "id", "status", "grantedAt", "revokedAt", "mandatory",
                "Purpose").map(c -> Arguments.of("{" + finalidade + "," + versao + ",\"" + c + "\":\"x\"}", c));
        return Stream.of(daFinalidade, daVersao, ausentesEExtras, desconhecidos).flatMap(s -> s);
    }

    @ParameterizedTest
    @MethodSource("camposRuins")
    void deve_apontar_o_campo_recusado_sem_coercao_nem_campo_extra(String corpo, String campo) throws Exception {
        // prova: M5 e tipo exato · mata: enum pelo número (0 vira TERMS); número virando texto; campo ignorado
        anaEntrou();

        MvcResult r = mvc.perform(conceder(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).as(corpo).containsOnly(campo);
        verifyNoInteractions(concessao);
    }

    @Test
    void deve_responder_415_a_corpo_que_nao_e_json() throws Exception {
        // prova: só application/json · mata: formulário aceito
        anaEntrou();

        mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM).contentType("text/plain").content("x"))
                .andExpect(problema(415, "unsupported-media-type", ROTA));
    }

    @Test
    void deve_responder_409_quando_o_caso_de_uso_recusa_a_versao() throws Exception {
        anaEntrou();
        when(concessao.grant(any())).thenThrow(new ConflitoException());

        mvc.perform(conceder("{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"test-v0\"}"))
                .andExpect(problema(409, "conflict", ROTA));
    }

    @Test
    void deve_responder_204_sem_corpo_levando_o_dono_e_a_finalidade_quando_revoga() throws Exception {
        // prova: o dono é o do bearer · mata: 200 com corpo; finalidade ou dono trocado
        anaEntrou();

        mvc.perform(revogar("BANK_SHARING")).andExpect(status().isNoContent()).andExpect(content().string(""));

        verify(revogacao).revoke(new RevokeConsentCommand(ANA, ConsentPurpose.BANK_SHARING, "127.0.0.1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bank_sharing", "Bank_Sharing", "BANK_SHARING%20", "%20BANK_SHARING", "bank-sharing", "0",
        "2", "MARKETING", "BANK_SHARING,TERMS"})
    void deve_recusar_com_400_a_finalidade_do_caminho_que_nao_e_exata(String finalidade) throws Exception {
        // prova: caixa exata e nunca 500 · mata: a conversão do Spring, que apara espaços; valueOf sem tratar
        anaEntrou();

        MvcResult r = mvc.perform(revogar(finalidade))
                .andExpect(problema(400, "validation", ROTA + "/" + finalidade)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly("purpose");
        verifyNoInteractions(revogacao);
    }

    @Test
    void deve_responder_404_quando_nao_ha_vigente_e_409_quando_e_obrigatorio() throws Exception {
        anaEntrou();
        doThrow(new RecursoNaoEncontradoException()).when(revogacao)
                .revoke(new RevokeConsentCommand(ANA, ConsentPurpose.BANK_SHARING, "127.0.0.1"));
        doThrow(new ConflitoException()).when(revogacao)
                .revoke(new RevokeConsentCommand(ANA, ConsentPurpose.TERMS, "127.0.0.1"));

        mvc.perform(revogar("BANK_SHARING")).andExpect(problema(404, "not-found", ROTA + "/BANK_SHARING"));
        mvc.perform(revogar("TERMS")).andExpect(problema(409, "conflict", ROTA + "/TERMS"));
    }

    @Test
    void deve_exigir_o_bearer_nas_tres_rotas() throws Exception {
        // prova: nenhuma rota pública · mata: permitAll
        mvc.perform(get(ROTA)).andExpect(problema(401, "unauthenticated", ROTA));
        mvc.perform(post(ROTA).contentType("application/json").content("{}"))
                .andExpect(problema(401, "unauthenticated", ROTA));
        mvc.perform(delete(ROTA + "/BANK_SHARING"))
                .andExpect(problema(401, "unauthenticated", ROTA + "/BANK_SHARING"));
        verifyNoInteractions(listagem, concessao, revogacao);
    }
}
