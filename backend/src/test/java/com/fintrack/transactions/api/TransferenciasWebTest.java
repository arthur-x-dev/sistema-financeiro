package com.fintrack.transactions.api;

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
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transfer;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/** M-0054: {@code POST /api/v1/transfers} na fatia. */
@WebMvcTest(controllers = TransferController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class TransferenciasWebTest {

    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID DE = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID PARA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final UUID GRUPO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000004");
    private static final UUID DEBITO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000005");
    private static final UUID CREDITO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000006");
    private static final UUID CATEGORIA = UUID.fromString("01940000-0000-7000-8000-000000000017");
    private static final String ROTA = "/api/v1/transfers";

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateTransfer transferir;

    private static Transaction perna(UUID id, UUID conta, Direction sentido) {
        return new Transaction(id, conta, Money.of("10.00", "BRL"), sentido, Transaction.Status.POSTED,
                Instant.parse("2026-01-10T13:00:00Z"), "Teste", null, CATEGORIA, Transaction.CategorySource.USER,
                Transaction.Origin.MANUAL,
                        null, false, Instant.parse("2026-01-15T12:00:00Z"), 0, List.of(), GRUPO, null, null);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(transferir.transfer(any())).thenReturn(new Transfer(GRUPO, perna(DEBITO, DE, Direction.DEBIT),
                perna(CREDITO, PARA, Direction.CREDIT)));
    }

    private static Map<String, Object> corpo() {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("fromAccountId", DE.toString());
        corpo.put("toAccountId", PARA.toString());
        corpo.put("amount", Map.of("amount", "10.00", "currency", "BRL"));
        corpo.put("bookedAt", "2026-01-10T10:00:00-03:00");
        corpo.put("description", "  test-descricao-reservada  ");
        return corpo;
    }

    private static MockHttpServletRequestBuilder pedido(String json) {
        return post(ROTA).header("Authorization", "Bearer " + BOM).contentType(MediaType.APPLICATION_JSON)
                .content(json).with(r -> {
                    r.setRemoteAddr("203.0.113.7");
                    return r;
                });
    }

    private static String json(Map<String, Object> corpo) {
        return new ObjectMapper().writeValueAsString(corpo);
    }

    @Test
    void deve_entregar_o_comando_e_responder_201_com_as_duas_pernas_e_sem_location() throws Exception {
        // prova: o comando e a forma da resposta · mata: userId de fora do token; contas trocadas; descrição sem
        // aparo; perna sem transferGroupId; merchantName ou notes como null; Location inventada (não há GET do par)
        mvc.perform(pedido(json(corpo()))).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.transferGroupId").value(GRUPO.toString()))
                .andExpect(jsonPath("$.debit.id").value(DEBITO.toString()))
                .andExpect(jsonPath("$.debit.accountId").value(DE.toString()))
                .andExpect(jsonPath("$.debit.direction").value("DEBIT"))
                .andExpect(jsonPath("$.debit.transferGroupId").value(GRUPO.toString()))
                .andExpect(jsonPath("$.debit.categoryId").value(CATEGORIA.toString()))
                .andExpect(jsonPath("$.debit.tags").isEmpty())
                .andExpect(jsonPath("$.debit.notes").doesNotExist())
                .andExpect(jsonPath("$.debit.merchantName").doesNotExist())
                .andExpect(jsonPath("$.credit.id").value(CREDITO.toString()))
                .andExpect(jsonPath("$.credit.accountId").value(PARA.toString()))
                .andExpect(jsonPath("$.credit.direction").value("CREDIT"))
                .andExpect(jsonPath("$.credit.transferGroupId").value(GRUPO.toString()))
                .andExpect(jsonPath("$.credit.amount.amount").value("10.00"));

        verify(transferir).transfer(new CreateTransfer.Command(DONO, DE, PARA, Money.of("10.00", "BRL"),
                Instant.parse("2026-01-10T13:00:00Z"), "test-descricao-reservada", "203.0.113.7"));
    }

    static Stream<Arguments> corposRecusados() {
        List<Arguments> casos = new ArrayList<>();
        for (String campo : corpo().keySet()) {
            Map<String, Object> sem = corpo();
            sem.remove(campo);
            casos.add(Arguments.of("sem " + campo, json(sem), campo));
            Map<String, Object> nulo = corpo();
            nulo.put(campo, null);
            casos.add(Arguments.of(campo + " nulo", json(nulo), campo));
        }
        casos.add(com("fromAccountId", "abc"));
        casos.add(com("toAccountId", 7));
        casos.add(com("amount", 10));
        casos.add(com("bookedAt", "2026-01-10"));
        casos.add(com("bookedAt", 1767950000));
        casos.add(com("description", "   "));
        casos.add(com("description", "x".repeat(101)));
        casos.add(com("description", "a\u0000b"));
        casos.add(com("description", 7));
        // o que é da perna ou da transação comum não entra na criação
        for (String estranho : List.of("notes", "tags", "categoryId", "direction", "accountId", "merchantName",
                "international", "transferGroupId", "installments")) {
            casos.add(com(estranho, "test"));
        }
        return casos.stream();
    }

    private static Arguments com(String campo, Object valor) {
        Map<String, Object> corpo = corpo();
        corpo.put(campo, valor);
        return Arguments.of(campo + " = " + valor, json(corpo), campo);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposRecusados")
    void deve_recusar_o_corpo_fora_da_forma_no_campo(String caso, String json, String campo) throws Exception {
        // prova: cinco campos obrigatórios e estritos, nenhum a mais · mata: campo sem @NotNull (500); campo
        // desconhecido ignorado; número como instante ou texto
        mvc.perform(pedido(json)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(campo));

        verifyNoInteractions(transferir);
    }

    @Test
    void deve_nao_escrever_valor_nem_descricao_no_toString_do_pedido_e_da_resposta() {
        // prova: nada da pessoa vai para log por engano · mata: toString gerado pelo record
        CreateTransferRequest pedido = new CreateTransferRequest(DE, PARA, Money.of("98.76", "BRL"), Instant.EPOCH,
                "test-descricao-reservada");
        TransferResponse resposta = TransferResponse.de(new Transfer(GRUPO, perna(DEBITO, DE, Direction.DEBIT),
                perna(CREDITO, PARA, Direction.CREDIT)));

        assertThat(pedido.toString() + resposta).doesNotContain("98.76", "10.00", "reservada", "Teste");
    }
}
