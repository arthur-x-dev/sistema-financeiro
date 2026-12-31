package com.fintrack.integrations.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.application.port.in.FindConnection;
import com.fintrack.integrations.application.port.in.ListConnections;
import com.fintrack.integrations.application.port.in.ListProviders;
import com.fintrack.integrations.application.port.in.StartConnection;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.port.Handoff;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0064: as quatro rotas na fatia: o que entregam e o que recusam. */
@WebMvcTest(controllers = {BankConnectionController.class, IntegrationProviderController.class})
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class ConexoesWebTest {

    private static final String ROTA = "/api/v1/bank-connections";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CONEXAO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID INSTITUICAO = UUID.fromString("019b76da-a800-7000-8000-000000000001");
    private static final String UMA = ROTA + "/" + CONEXAO;
    private static final Instant CRIADA = Instant.parse("2026-01-15T12:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean StartConnection iniciar;
    @MockitoBean ListConnections listar;
    @MockitoBean FindConnection ler;
    @MockitoBean ListProviders provedores;

    private static ConnectionView conexao(String provedor) {
        return new ConnectionView(CONEXAO, INSTITUICAO, provedor, ConnectionStatus.EXPIRED, "PROVIDER_DISABLED",
                CRIADA.plusSeconds(60), CRIADA.plusSeconds(30), CRIADA);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(iniciar.start(any())).thenReturn(new StartConnection.Result(conexao("simulado"),
                new Handoff(Handoff.Type.WIDGET, null, "test-handoff-widget", CRIADA.plusSeconds(600))));
        when(ler.find(DONO, CONEXAO)).thenReturn(Optional.of(conexao("test-outro")));
        when(listar.list(any(), any(), any())).thenAnswer(
                i -> Pagina.de(List.of(conexao("simulado")), i.getArgument(2), 1));
        when(provedores.providers()).thenReturn(List.of(new ProviderId("simulado"), new ProviderId("test-outro")));
    }

    private static MockHttpServletRequestBuilder comToken(MockHttpServletRequestBuilder pedido) {
        return pedido.header("Authorization", "Bearer " + BOM).with(r -> {
            r.setRemoteAddr("203.0.113.7");
            return r;
        });
    }

    private static MockHttpServletRequestBuilder criacao(String corpo) {
        return comToken(post(ROTA)).contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    @Test
    void deve_responder_201_com_o_handoff_e_o_dono_do_token() throws Exception {
        // prova: o comando leva o principal e o IP; o WIDGET sai com o token · mata: dono vindo do corpo; handoff
        // resumido pelo toString
        mvc.perform(criacao("{\"institutionId\":\"" + INSTITUICAO + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(CONEXAO.toString()))
                .andExpect(jsonPath("$.handoff.type").value("WIDGET"))
                .andExpect(jsonPath("$.handoff.token").value("test-handoff-widget"))
                .andExpect(jsonPath("$.handoff.expiresAt").value("2026-01-15T12:10:00Z"));

        ArgumentCaptor<StartConnection.Command> comando = ArgumentCaptor.forClass(StartConnection.Command.class);
        verify(iniciar).start(comando.capture());
        assertThat(comando.getValue())
                .isEqualTo(new StartConnection.Command(DONO, INSTITUICAO, "203.0.113.7"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"institutionId\":null}"})
    void deve_aceitar_a_instituicao_ausente(String corpo) throws Exception {
        // prova: a instituição é opcional · mata: @NotNull
        mvc.perform(criacao(corpo)).andExpect(status().isCreated());

        verify(iniciar).start(new StartConnection.Command(DONO, null, "203.0.113.7"));
    }

    @Test
    void deve_mostrar_a_conexao_sem_handoff_e_dizer_se_e_simulada() throws Exception {
        // prova: campos do GET; simulated pelo id do provedor · mata: handoff no GET; simulated fixo
        String corpo = mvc.perform(comToken(get(UMA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"))
                .andExpect(jsonPath("$.statusReason").value("PROVIDER_DISABLED"))
                .andExpect(jsonPath("$.provider").value("test-outro"))
                .andExpect(jsonPath("$.simulated").value(false))
                .andExpect(jsonPath("$.institutionId").value(INSTITUICAO.toString()))
                .andExpect(jsonPath("$.consentExpiresAt").value("2026-01-15T12:01:00Z"))
                .andExpect(jsonPath("$.lastSyncedAt").value("2026-01-15T12:00:30Z"))
                .andExpect(jsonPath("$.createdAt").value("2026-01-15T12:00:00Z"))
                .andReturn().getResponse().getContentAsString();

        assertThat(corpo).doesNotContain("handoff");
    }

    @Test
    void deve_listar_os_provedores() throws Exception {
        // prova: forma da lista · mata: simulated verdadeiro para todos
        mvc.perform(comToken(get("/api/v1/integrations/providers"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("simulado"))
                .andExpect(jsonPath("$[0].simulated").value(true))
                .andExpect(jsonPath("$[1].id").value("test-outro"))
                .andExpect(jsonPath("$[1].simulated").value(false));
    }

    @Test
    void deve_listar_com_o_padrao_e_repassar_o_filtro() throws Exception {
        // prova: createdAt,desc e o enum do filtro · mata: padrão ascendente; filtro ignorado
        mvc.perform(comToken(get(ROTA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(CONEXAO.toString()))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        mvc.perform(comToken(get(ROTA + "?status=REVOKED"))).andExpect(status().isOk());

        verify(listar).list(DONO, null,
                new PedidoDePagina(0, 20, "createdAt", PedidoDePagina.Direcao.DESC));
        verify(listar).list(eq(DONO), eq(ConnectionStatus.REVOKED), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=active", "status=x", "size=101", "page=-1", "sort=status"})
    void deve_recusar_a_consulta_fora_do_contrato(String consulta) throws Exception {
        // prova: 400 sem chegar ao caso de uso · mata: enum por valueOf (500)
        mvc.perform(comToken(get(ROTA + "?" + consulta))).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(listar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"institutionId\":\"x\"}", "{\"institutionId\":7}", "{\"userId\":\"x\"}", "[]", "{"})
    void deve_recusar_o_corpo_fora_da_forma(String corpo) throws Exception {
        // prova: 400 sem chegar ao caso de uso · mata: campo desconhecido aceito; número virando id
        mvc.perform(criacao(corpo)).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(iniciar);
    }

    @Test
    void deve_traduzir_as_recusas_do_caso_de_uso() throws Exception {
        // prova: 409, 503 e 400 no campo · mata: erro do caso de uso como 500
        when(iniciar.start(any())).thenThrow(new ConflitoException(),
                new ServicoIndisponivelException(new IllegalStateException("test-causa")),
                new CampoInvalidoException("institutionId", "validation.instituicao"));

        mvc.perform(criacao("{}")).andExpect(problema(409, "conflict", ROTA));
        mvc.perform(criacao("{}")).andExpect(problema(503, "provider-unavailable", ROTA));
        mvc.perform(criacao("{}")).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value("institutionId"));
    }

    @Test
    void deve_responder_404_quando_a_conexao_nao_e_do_dono() throws Exception {
        // prova: vazio é 404 · mata: 200 com corpo vazio
        String outra = ROTA + "/" + UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000009");

        mvc.perform(comToken(get(outra))).andExpect(problema(404, "not-found", outra));
    }

    @Test
    void deve_exigir_token() throws Exception {
        // prova: rota protegida · mata: permitAll
        mvc.perform(get(ROTA)).andExpect(problema(401, "unauthenticated", ROTA));
        mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(iniciar, listar);
    }
}
