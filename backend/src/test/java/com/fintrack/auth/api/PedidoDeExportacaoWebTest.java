package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.RequestOwnDataExport;
import com.fintrack.auth.application.port.in.RequestOwnDataExportCommand;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.ProblemaMatchers;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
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

/** M-0034, {@code POST /api/v1/users/me/data-exports} na fatia: a senha no corpo, o 202 e os erros. */
@WebMvcTest(controllers = PedidoDeExportacaoController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class PedidoDeExportacaoWebTest {

    private static final String ROTA = "/api/v1/users/me/data-exports";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final String SENHA = "test-senha-atual-de-teste-1";
    private static final String CORPO = "{\"currentPassword\":\"" + SENHA + "\"}";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    RequestOwnDataExport exportacao;

    private void anaEntrou() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    private static MockHttpServletRequestBuilder pedir(String corpo) {
        return post(ROTA).header("Authorization", "Bearer " + BOM).contentType("application/json").content(corpo);
    }

    @Test
    void deve_responder_202_com_o_pedido_pendente_e_sem_a_senha() throws Exception {
        // prova: o contrato da M-0014 continua no sucesso · mata: 200 ou 201; campos nulos no corpo; senha ecoada;
        // id vindo de fora do Principal; IP não repassado
        anaEntrou();
        when(exportacao.request(any())).thenReturn(new DataExport(ID, DataExportStatus.PENDING,
                Instant.parse("2026-01-15T12:00:00Z"), null, null, null));

        MvcResult r = mvc.perform(pedir(CORPO)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.requestedAt").value("2026-01-15T12:00:00Z"))
                .andExpect(jsonPath("$.length()").value(3))
                .andReturn();

        assertThat(r.getResponse().getContentAsString()).doesNotContain(SENHA);
        verify(exportacao).request(new RequestOwnDataExportCommand(ANA, SENHA, "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{}|currentPassword",
            "{\"currentPassword\":null}|currentPassword",
            "{\"currentPassword\":\"\"}|currentPassword",
            "{\"currentPassword\":\"test-x\",\"userId\":\"x\"}|userId"})
    void deve_recusar_o_corpo_sem_a_senha_ou_com_campo_a_mais_sem_chamar_nada(String corpo, String campo)
            throws Exception {
        // prova: a senha é obrigatória · mata: sem validação; campo desconhecido ignorado
        anaEntrou();

        MvcResult r = mvc.perform(pedir(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly(campo);
        verifyNoInteractions(exportacao);
    }

    @Test
    void deve_recusar_a_senha_com_129_caracteres_sem_chamar_nada() throws Exception {
        // prova: o Argon2 não recebe texto sem limite · mata: sem @Size(max = 128)
        anaEntrou();

        mvc.perform(pedir("{\"currentPassword\":\"" + "a".repeat(129) + "\"}"))
                .andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(exportacao);
    }

    @Test
    void deve_recusar_com_415_o_pedido_antigo_sem_corpo() throws Exception {
        // prova: o cliente antigo não passa · mata: corpo opcional; rota antiga mantida ao lado
        anaEntrou();

        mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(problema(415, "unsupported-media-type", ROTA));

        verifyNoInteractions(exportacao);
    }

    @Test
    void deve_responder_400_no_campo_da_senha_e_429_com_Retry_After() throws Exception {
        // prova: erro de digitação não desloga e o limite sai no catálogo · mata: 401 ou 403; 500
        anaEntrou();
        when(exportacao.request(any())).thenThrow(new SenhaAtualIncorretaException());

        MvcResult r = mvc.perform(pedir(CORPO)).andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly("currentPassword");
        assertThat(r.getResponse().getContentAsString()).doesNotContain(SENHA);

        org.mockito.Mockito.reset(exportacao);
        when(exportacao.request(any())).thenThrow(new LimiteExcedidoException(Duration.ofSeconds(60)));
        mvc.perform(pedir(CORPO)).andExpect(problema(429, "rate-limited", ROTA))
                .andExpect(header().string("Retry-After", "60"));
    }

    @Test
    void deve_responder_401_sem_bearer_sem_chamar_nada() throws Exception {
        // prova: rota protegida · mata: POST no permitAll
        mvc.perform(post(ROTA).contentType("application/json").content(CORPO))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(exportacao);
    }
}
