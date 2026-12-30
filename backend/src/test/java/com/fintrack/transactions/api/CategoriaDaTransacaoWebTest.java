package com.fintrack.transactions.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0052: {@code PUT /api/v1/transactions/{id}/category} na fatia. */
@WebMvcTest(controllers = TransactionController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class CategoriaDaTransacaoWebTest {

    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID CATEGORIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000004");
    private static final String ROTA = "/api/v1/transactions/" + ID + "/category";
    private static final String CORPO = "{\"categoryId\":\"" + CATEGORIA + "\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateTransaction criar;
    @MockitoBean FindTransaction ler;
    @MockitoBean UpdateTransaction editar;
    @MockitoBean DeleteTransaction excluir;
    @MockitoBean SearchTransactions buscar;
    @MockitoBean CategorizeTransaction categorizar;

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(categorizar.categorize(any())).thenReturn(new Transaction(ID, UUID.randomUUID(), Money.of("10.00", "BRL"),
                Direction.DEBIT, Transaction.Status.POSTED, Instant.parse("2026-01-10T13:00:00Z"), "Teste Compra", null,
                CATEGORIA, Transaction.CategorySource.USER, Transaction.Origin.MANUAL, null, false,
                Instant.parse("2026-01-15T12:00:00Z"), 8, List.of(), null, null, null));
    }

    private static MockHttpServletRequestBuilder pedido(String etag, String corpo) {
        MockHttpServletRequestBuilder pedido = put(ROTA).header("Authorization", "Bearer " + BOM)
                .contentType(MediaType.APPLICATION_JSON).content(corpo).with(r -> {
                    r.setRemoteAddr("203.0.113.7");
                    return r;
                });
        return etag == null ? pedido : pedido.header("If-Match", etag);
    }

    @Test
    void deve_entregar_o_dono_o_id_a_versao_e_a_categoria_e_responder_com_a_etag_nova() throws Exception {
        // prova: o comando e o 200 · mata: userId de fora do token; versão do If-Match ignorada; ETag ausente ou velha
        mvc.perform(pedido("\"7\"", CORPO)).andExpect(status().isOk()).andExpect(header().string("ETag", "\"8\""))
                .andExpect(jsonPath("$.categoryId").value(CATEGORIA.toString()))
                .andExpect(jsonPath("$.categorySource").value("USER"));

        verify(categorizar).categorize(new CategorizeTransaction.Command(DONO, ID, 7, CATEGORIA, "203.0.113.7"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"categoryId\":null}", "{\"categoryId\":\"abc\"}", "{\"categoryId\":7}",
        "{\"categoryId\":\"\"}", "{\"categoryId\":\"0198a1b2-c3d4-7e5f-8a9b-000000000004\",\"notes\":\"Teste\"}",
        "{\"categoryId\":\"0198a1b2-c3d4-7e5f-8a9b-000000000004\",\"categorySource\":\"RULE\"}", "", "{"})
    void deve_recusar_o_corpo_que_nao_e_so_uma_categoria(String corpo) throws Exception {
        // prova: categoryId obrigatório e único; limpar é do PATCH · mata: null aceito; campo desconhecido ignorado;
        // NullPointerException em 500
        mvc.perform(pedido("\"7\"", corpo)).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(categorizar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7", "\"abc\"", "W/\"7\"", "*", "\"-1\""})
    void deve_recusar_o_if_match_fora_da_forma(String etag) throws Exception {
        // prova: a mesma regra do PATCH · mata: versão lida de qualquer texto (500); curinga aceito
        mvc.perform(pedido(etag, CORPO)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value("If-Match"));

        verifyNoInteractions(categorizar);
    }

    @Test
    void deve_exigir_o_if_match() throws Exception {
        // prova: sem pré-condição não há escrita · mata: If-Match opcional
        mvc.perform(pedido(null, CORPO)).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(categorizar);
    }
}
