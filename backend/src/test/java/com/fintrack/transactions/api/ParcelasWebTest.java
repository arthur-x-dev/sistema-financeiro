package com.fintrack.transactions.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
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
import org.springframework.test.web.servlet.ResultActions;

/** M-0055: {@code installments} no pedido e os dados de parcela na resposta. */
@WebMvcTest(controllers = TransactionController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class ParcelasWebTest {

    private static final String ROTA = "/api/v1/transactions";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final UUID GRUPO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000004");
    private static final String UMA = ROTA + "/" + ID;

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateTransaction criar;
    @MockitoBean FindTransaction ler;
    @MockitoBean UpdateTransaction editar;
    @MockitoBean DeleteTransaction excluir;
    @MockitoBean SearchTransactions buscar;
    @MockitoBean CategorizeTransaction categorizar;

    private static Transaction transacao(Transaction.Installment parcela) {
        return new Transaction(ID, CONTA, Money.of("10.00", "BRL"), Direction.DEBIT, Transaction.Status.PENDING,
                Instant.parse("2026-02-10T13:00:00Z"), "Teste", null, null, Transaction.CategorySource.NONE,
                Transaction.Origin.MANUAL, null, false, Instant.parse("2026-01-15T12:00:00Z"), 0, List.of(), null,
                parcela, null);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(criar.create(any())).thenReturn(transacao(new Transaction.Installment(GRUPO, 1, 3)));
    }

    private ResultActions criacao(String parcelas) throws Exception {
        String corpo = "{\"accountId\":\"" + CONTA + "\",\"amount\":{\"amount\":\"30.00\",\"currency\":\"BRL\"},"
                + "\"direction\":\"DEBIT\",\"bookedAt\":\"2026-02-10T13:00:00Z\",\"description\":\"Teste\""
                + (parcelas == null ? "" : ",\"installments\":" + parcelas) + "}";
        return mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM).contentType(MediaType.APPLICATION_JSON)
                .content(corpo));
    }

    private CreateTransaction.Command recebido() {
        ArgumentCaptor<CreateTransaction.Command> comando = ArgumentCaptor.forClass(CreateTransaction.Command.class);
        verify(criar).create(comando.capture());
        return comando.getValue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2", "48"})
    void deve_entregar_o_numero_de_parcelas_e_responder_com_os_dados_dela(String parcelas) throws Exception {
        // prova: as duas bordas chegam ao caso de uso e a resposta · mata: campo ignorado; limite errado por um; campo
        // de parcela fora da resposta ou trocado
        criacao(parcelas).andExpect(status().isCreated())
                .andExpect(jsonPath("$.installmentGroupId").value(GRUPO.toString()))
                .andExpect(jsonPath("$.installmentNumber").value(1))
                .andExpect(jsonPath("$.installmentTotal").value(3))
                .andExpect(jsonPath("$.status").value("PENDING"));

        assertThat(recebido().installments()).isEqualTo(Integer.valueOf(parcelas));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "-"})
    void deve_tratar_ausente_e_null_como_lancamento_unico(String parcelas) throws Exception {
        // prova: opcional · mata: padrão 1; NullPointerException
        when(criar.create(any())).thenReturn(transacao(null));

        criacao(parcelas.equals("-") ? null : parcelas).andExpect(status().isCreated())
                .andExpect(jsonPath("$.installmentGroupId").doesNotExist())
                .andExpect(jsonPath("$.installmentNumber").doesNotExist())
                .andExpect(jsonPath("$.installmentTotal").doesNotExist());

        assertThat(recebido().installments()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "0", "-1", "49", "2.5", "2.0", "1e1", "\"3\"", "true", "[3]", "{}", "4294967298",
        "99999999999999999999"})
    void deve_recusar_o_numero_de_parcelas_fora_de_2_a_48_ou_que_nao_e_inteiro(String parcelas) throws Exception {
        // prova: entrada estrita no campo · mata: texto ou decimal convertido; inteiro que dá a volta (4294967298 vira
        // 2); sem teto (IllegalArgumentException do split em 500)
        criacao(parcelas).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value("installments"));

        verifyNoInteractions(criar);
    }

    @Test
    void deve_recusar_installments_na_edicao() throws Exception {
        // prova: o parcelamento não se edita · mata: campo ignorado no PATCH
        mvc.perform(patch(UMA).header("Authorization", "Bearer " + BOM).header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"installments\":3}"))
                .andExpect(problema(400, "validation", UMA));

        verifyNoInteractions(editar);
    }
}
