package com.fintrack.transactions.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

/** M-0049: {@code /api/v1/transactions} na fatia: o que a rota entrega e o que recusa antes do caso de uso. */
@WebMvcTest(controllers = TransactionController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class TransacoesWebTest {

    private static final String ROTA = "/api/v1/transactions";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final String UMA = ROTA + "/" + ID;
    private static final Instant QUANDO = Instant.parse("2026-01-10T13:00:00Z");

    private static final Map<String, String> BASE = Map.of(
            "accountId", "\"" + CONTA + "\"",
            "amount", "{\"amount\":\"10.00\",\"currency\":\"BRL\"}",
            "direction", "\"DEBIT\"",
            "bookedAt", "\"2026-01-10T10:00:00-03:00\"",
            "description", "\"  Teste Compra  \"");

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateTransaction criar;
    @MockitoBean FindTransaction ler;
    @MockitoBean UpdateTransaction editar;
    @MockitoBean DeleteTransaction excluir;
    @MockitoBean SearchTransactions buscar;
    @MockitoBean CategorizeTransaction categorizar;

    private static Transaction transacao() {
        return new Transaction(ID, CONTA, Money.of("10.00", "BRL"), Direction.DEBIT, Transaction.Status.POSTED, QUANDO,
                "Teste Compra", null, null, Transaction.CategorySource.NONE, Transaction.Origin.MANUAL, null, false,
                Instant.parse("2026-01-15T12:00:00Z"), 7, List.of(), null, null, null);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(criar.create(any())).thenReturn(transacao());
        when(editar.update(any())).thenReturn(transacao());
        when(ler.find(DONO, ID)).thenReturn(Optional.of(transacao()));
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

    private static MockHttpServletRequestBuilder edicao(String corpo) {
        return comToken(patch(UMA)).header("If-Match", "\"7\"").contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    /** O corpo válido com um campo trocado, acrescentado ou, com valor nulo, tirado. */
    private static String corpo(String campo, String valor) {
        Map<String, String> campos = new java.util.TreeMap<>(BASE);
        if (valor == null) {
            campos.remove(campo);
        } else {
            campos.put(campo, valor);
        }
        return campos.entrySet().stream().map(e -> "\"" + e.getKey() + "\":" + e.getValue())
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }

    @Test
    void deve_criar_com_o_dono_do_token_o_texto_aparado_e_omitir_o_que_nao_tem_valor() throws Exception {
        // prova: o comando e a forma do 201 · mata: userId de fora do token; descrição sem strip; offset ignorado;
        // campo nulo publicado como null; international sem padrão false; dinheiro como número
        String resposta = mvc.perform(criacao(corpo("merchantName", "\" Teste Loja \""))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        ArgumentCaptor<CreateTransaction.Command> comando = ArgumentCaptor.forClass(CreateTransaction.Command.class);
        verify(criar).create(comando.capture());
        assertThat(comando.getValue()).isEqualTo(new CreateTransaction.Command(DONO, CONTA, Money.of("10.00", "BRL"),
                Direction.DEBIT, QUANDO, "Teste Compra", "Teste Loja", null, null, false, List.of(),
                        null, null, "203.0.113.7"));
        assertThat((Map<String, Object>) JsonPath.read(resposta, "$")).isEqualTo(Map.ofEntries(
                Map.entry("id", ID.toString()), Map.entry("accountId", CONTA.toString()),
                Map.entry("amount", Map.of("amount", "10.00", "currency", "BRL")), Map.entry("direction", "DEBIT"),
                Map.entry("status", "POSTED"), Map.entry("bookedAt", "2026-01-10T13:00:00Z"),
                Map.entry("description", "Teste Compra"), Map.entry("categorySource", "NONE"),
                Map.entry("origin", "MANUAL"), Map.entry("international", false), Map.entry("version", 7),
                Map.entry("createdAt", "2026-01-15T12:00:00Z"), Map.entry("tags", List.of())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "userId", "version", "status", "origin", "categorySource", "createdAt",
        "transferGroupId", "installmentGroupId", "installmentNumber", "installmentTotal"})
    void deve_recusar_o_campo_que_a_pessoa_nao_manda_sem_criar_nem_editar(String campo) throws Exception {
        // prova: M5 nos dois corpos; o que é de ficha futura também · mata: campo ignorado em silêncio
        mvc.perform(criacao(corpo(campo, "\"POSTED\""))).andExpect(problema(400, "validation", ROTA));
        mvc.perform(edicao("{\"notes\":\"Teste\",\"" + campo + "\":\"POSTED\"}"))
                .andExpect(problema(400, "validation", UMA));

        verifyNoInteractions(criar, editar);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "accountId|\"abc\"", "accountId|null", "amount|null", "amount|10.00", "direction|\"debit\"",
        "direction|0", "direction|null", "bookedAt|null", "bookedAt|0", "bookedAt|1768482000.5",
        "bookedAt|\"2026-01-10\"", "bookedAt|\"2026-01-10T10:00:00\"", "description|null", "description|\"\"",
        "description|\"   \"", "description|123", "description|\"a\\u0000b\"", "description|\"a\\ud800\"",
        "description|\"a\\u202Eb\"", "description|\"a\\nb\"", "merchantName|\"  \"", "merchantName|7",
        "merchantName|\"a\\u0000\"", "categoryId|\"abc\"", "notes|7", "notes|\"a\\u0000b\"", "notes|\"a\\udc00\"",
        "international|\"true\"", "international|1"})
    void deve_recusar_o_valor_invalido_no_proprio_campo_sem_criar(String campo, String valor) throws Exception {
        // prova: cada tipo e cada texto hostil · mata: número virando instante, texto ou booleano; ordinal do enum;
        // data sem fuso aceita; U+0000 chegando ao banco (500)
        mvc.perform(criacao(corpo(campo, valor))).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(campo));

        verifyNoInteractions(criar);
    }

    @ParameterizedTest
    @CsvSource({"description, 100", "merchantName, 100", "notes, 500"})
    void deve_aceitar_o_texto_no_limite_e_recusar_um_a_mais(String campo, int limite) throws Exception {
        // prova: G5 nos dois lados · mata: sem limite; limite errado por um
        mvc.perform(criacao(corpo(campo, "\"" + "a".repeat(limite) + "\""))).andExpect(status().isCreated());
        mvc.perform(criacao(corpo(campo, "\"" + "a".repeat(limite + 1) + "\"")))
                .andExpect(problema(400, "validation", ROTA)).andExpect(jsonPath("$.errors[0].field").value(campo));
    }

    @Test
    void deve_aceitar_nota_de_varias_linhas() throws Exception {
        // prova: nota não é nome · mata: a regra do nome de exibição aplicada à nota
        mvc.perform(criacao(corpo("notes", "\"linha um\\nlinha dois\""))).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"accountId", "amount", "direction", "bookedAt", "description"})
    void deve_exigir_o_campo_obrigatorio_na_criacao(String campo) throws Exception {
        // prova: ausente é 400 no campo · mata: padrão inventado; NullPointerException em 500
        mvc.perform(criacao(corpo(campo, null))).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(campo));

        verifyNoInteractions(criar);
    }

    @Test
    void deve_separar_o_campo_ausente_do_nulo_explicito_na_edicao() throws Exception {
        // prova: ausente fica, null limpa o opcional · mata: null tratado como ausente; ausente tratado como limpar;
        // If-Match ignorado
        mvc.perform(edicao("{\"description\":\" Nova \",\"merchantName\":null,\"categoryId\":null,\"notes\":null}"))
                .andExpect(status().isOk());

        ArgumentCaptor<UpdateTransaction.Command> comando = ArgumentCaptor.forClass(UpdateTransaction.Command.class);
        verify(editar).update(comando.capture());
        assertThat(comando.getValue()).isEqualTo(new UpdateTransaction.Command(DONO, ID, 7, null, null, null, null,
                "Nova", null, null, null, null, Set.of("merchantName", "categoryId", "notes"), null, "203.0.113.7"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"{}|body", "{\"accountId\":null}|accountId", "{\"amount\":null}|amount",
        "{\"direction\":null}|direction", "{\"bookedAt\":null}|bookedAt", "{\"description\":null}|description",
        "{\"international\":null}|international", "{\"direction\":\"X\"}|direction"})
    void deve_recusar_a_edicao_invalida_sem_gravar(String corpo, String campo) throws Exception {
        // prova: obrigatório não se limpa, corpo vazio não sobe versão · mata: null virando «não mudar»; PATCH vazio
        mvc.perform(edicao(corpo)).andExpect(problema(400, "validation", UMA))
                .andExpect(jsonPath("$.errors[0].field").value(campo));

        verifyNoInteractions(editar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "7", "W/\"7\"", "\"abc\"", "*"})
    void deve_exigir_o_if_match_na_forma_da_etag(String etag) throws Exception {
        // prova: sem pré-condição válida nada muda · mata: If-Match opcional; curinga aceito
        MockHttpServletRequestBuilder pedido = comToken(patch(UMA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"notes\":\"Teste\"}");
        if (!etag.isEmpty()) {
            pedido.header("If-Match", etag);
        }

        mvc.perform(pedido).andExpect(problema(400, "validation", UMA))
                .andExpect(jsonPath("$.errors[0].field").value("If-Match"));

        verifyNoInteractions(editar);
    }

    @Test
    void deve_ler_com_etag_responder_404_no_que_nao_e_do_dono_e_excluir_com_204() throws Exception {
        // prova: a ETag, o 404 e o que chega à exclusão · mata: ETag sem aspas; 200 vazio; userId e id trocados
        mvc.perform(comToken(get(UMA))).andExpect(status().isOk()).andExpect(header().string("ETag", "\"7\""));
        mvc.perform(edicao("{\"notes\":\"Teste\"}")).andExpect(header().string("ETag", "\"7\""));
        String outra = ROTA + "/" + DONO;
        mvc.perform(comToken(get(outra))).andExpect(problema(404, "not-found", outra));
        mvc.perform(comToken(delete(UMA))).andExpect(status().isNoContent());

        verify(excluir).delete(DONO, ID, "203.0.113.7");
    }
}
