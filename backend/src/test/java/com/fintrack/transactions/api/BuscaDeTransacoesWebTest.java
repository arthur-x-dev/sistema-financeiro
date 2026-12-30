package com.fintrack.transactions.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0050: {@code GET /api/v1/transactions} na fatia: o que a rota entrega ao caso de uso e o que recusa antes dele. */
@WebMvcTest(controllers = TransactionController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class BuscaDeTransacoesWebTest {

    private static final String ROTA = "/api/v1/transactions";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final UUID CATEGORIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000004");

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
        Transaction uma = new Transaction(ID, CONTA, Money.of("10.00", "BRL"), Direction.DEBIT,
                Transaction.Status.POSTED, Instant.parse("2026-01-10T13:00:00Z"), "Teste Compra", null, null,
                Transaction.CategorySource.NONE, Transaction.Origin.MANUAL, null, false,
                Instant.parse("2026-01-15T12:00:00Z"), 7, List.of(), null, null, null);
        when(buscar.search(any())).thenReturn(Pagina.de(List.of(uma), PedidoDePagina.de(0, 20, null,
                java.util.Set.of()), 41));
    }

    private static MockHttpServletRequestBuilder busca() {
        return get(ROTA).header("Authorization", "Bearer " + BOM);
    }

    private SearchTransactions.Query consultaDe(MockHttpServletRequestBuilder pedido) throws Exception {
        mvc.perform(pedido).andExpect(status().isOk());
        ArgumentCaptor<SearchTransactions.Query> consulta = ArgumentCaptor.forClass(SearchTransactions.Query.class);
        verify(buscar).search(consulta.capture());
        return consulta.getValue();
    }

    private void recusaNoCampo(MockHttpServletRequestBuilder pedido, String campo) throws Exception {
        mvc.perform(pedido).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value(campo));
        verifyNoInteractions(buscar);
    }

    @Test
    void deve_buscar_pelo_dono_do_token_com_a_data_decrescente_e_sem_filtro_por_padrao() throws Exception {
        // prova: os padrões · mata: dono vindo de parâmetro; padrão asc ou por outro campo; size de outro padrão;
        // filtro inventado; parâmetro desconhecido recusado
        SearchTransactions.Query consulta = consultaDe(busca()
                .param("userId", UUID.randomUUID().toString()).param("desconhecido", "x"));

        assertThat(consulta).isEqualTo(new SearchTransactions.Query(DONO,
                new PedidoDePagina(0, 20, "bookedAt", PedidoDePagina.Direcao.DESC), null, null, null, null, null, null,
                null, null, null, null));
    }

    @Test
    void deve_entregar_cada_parametro_ao_caso_de_uso_como_veio() throws Exception {
        // prova: nenhum parâmetro se perde nem troca de lugar · mata: from e to trocados; min e max trocados; q
        // aparado ou em minúsculas; status ou direção ignorados; accountId no lugar de categoryId
        SearchTransactions.Query consulta = consultaDe(busca()
                .param("page", "2").param("size", "50").param("sort", "amount,asc")
                .param("from", "2026-01-02").param("to", "2026-01-31")
                .param("accountId", CONTA.toString()).param("categoryId", CATEGORIA.toString())
                .param("minAmount", "1.5").param("maxAmount", "999999999999.9999")
                .param("q", " Test Padaria ").param("status", "PENDING").param("direction", "CREDIT"));

        assertThat(consulta).usingRecursiveComparison().withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(new SearchTransactions.Query(DONO,
                        new PedidoDePagina(2, 50, "amount", PedidoDePagina.Direcao.ASC), LocalDate.of(2026, 1, 2),
                        LocalDate.of(2026, 1, 31), CONTA, CATEGORIA, new BigDecimal("1.5"),
                        new BigDecimal("999999999999.9999"), " Test Padaria ", Transaction.Status.PENDING,
                        Direction.CREDIT, null));
    }

    @Test
    void deve_tratar_o_parametro_vazio_e_o_q_em_branco_como_sem_filtro() throws Exception {
        // prova: precedente das contas e da M-0016 · mata: 400 no vazio; q só de espaços filtrando; sort vazio sem
        // o padrão
        SearchTransactions.Query consulta = consultaDe(busca().param("from", "").param("to", "")
                .param("accountId", "").param("categoryId", "").param("minAmount", "").param("maxAmount", "")
                .param("q", "   ").param("status", "").param("direction", "").param("sort", "").param("page", "")
                .param("size", ""));

        assertThat(consulta).isEqualTo(new SearchTransactions.Query(DONO,
                new PedidoDePagina(0, 20, "bookedAt", PedidoDePagina.Direcao.DESC), null, null, null, null, null, null,
                null, null, null, null));
    }

    @ParameterizedTest
    @CsvSource({"'bookedAt', bookedAt, ASC", "'amount,desc', amount, DESC", "'description', description, ASC",
        "'bookedAt,DESC', bookedAt, DESC"})
    void deve_ordenar_pelos_tres_campos(String sort, String campo, PedidoDePagina.Direcao direcao) throws Exception {
        // prova: a lista branca · mata: campo esquecido; direção ignorada
        assertThat(consultaDe(busca().param("sort", sort)).page())
                .isEqualTo(new PedidoDePagina(0, 20, campo, direcao));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "from|2026-13-01", "from|2026-02-30", "from|10/01/2026", "from|2026-1-5", "from|2026-01-10T00:00:00Z",
        "from|+999999999-12-31", "from|hoje", "to|2026-02-29", "to|+999999999-12-31", "to|20260110",
        "accountId|abc", "categoryId|abc",
        "minAmount|abc", "minAmount|1e3", "minAmount|1E+3", "minAmount|-1", "minAmount|-0.01", "minAmount|+1",
        "minAmount|1,50", "minAmount|1.", "minAmount|.5", "minAmount|NaN", "minAmount|Infinity", "minAmount|0x10",
        "minAmount|1.00001", "minAmount|1234567890123", "maxAmount|-1", "maxAmount|1e999999999", "maxAmount|1_000",
        "status|posted", "status|DONE", "direction|debit", "direction|TRANSFER",
        "sort|id", "sort|createdAt", "sort|amount,up", "sort|amount;drop", "size|0", "size|101", "page|-1"})
    void deve_recusar_o_valor_fora_do_contrato_no_campo(String campo, String valor) throws Exception {
        // prova: 400 no campo antes do caso de uso · mata: 500; new BigDecimal que aceita expoente e sinal; data lida
        // com tolerância; ano sem limite; enum sem olhar a caixa; sort livre
        recusaNoCampo(busca().param(campo, valor), campo);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "10", "10.5", "0.0001", "999999999999.9999", "007"})
    void deve_aceitar_o_valor_decimal_em_texto(String valor) throws Exception {
        // prova: a borda do formato · mata: exigir duas casas; recusar o zero; teto menor
        assertThat(consultaDe(busca().param("minAmount", valor)).minAmount()).isEqualByComparingTo(valor);
    }

    @ParameterizedTest
    @CsvSource({"from, to, 2026-01-10, 2026-01-10", "from, to, 0001-01-01, 9999-12-31",
        "minAmount, maxAmount, 10.00, 10", "minAmount, maxAmount, 9, 10"})
    void deve_aceitar_o_intervalo_de_um_ponto_e_comparar_como_numero(String de, String ate, String a, String b)
            throws Exception {
        // prova: a borda do intervalo · mata: `>=` no lugar de `>`; valores comparados como texto ou com equals
        mvc.perform(busca().param(de, a).param(ate, b)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource({"from, to, 2026-01-11, 2026-01-10, to", "minAmount, maxAmount, 10.00, 9.99, maxAmount",
        "minAmount, maxAmount, 10, 9, maxAmount"})
    void deve_recusar_o_intervalo_invertido_no_fim_dele(String de, String ate, String a, String b, String campo)
            throws Exception {
        // prova: G2 · mata: 200 com lista vazia; erro no campo errado
        recusaNoCampo(busca().param(de, a).param(ate, b), campo);
    }

    @ParameterizedTest
    @MethodSource("textosRecusados")
    void deve_recusar_o_q_longo_demais_ou_com_o_caractere_nulo(String texto) throws Exception {
        // prova: q não passa pela regra do corpo JSON · mata: sem teto; U+0000 chegando ao banco (500)
        recusaNoCampo(busca().param("q", texto), "q");
    }

    static List<String> textosRecusados() {
        return List.of("a".repeat(255), "test\u0000", "\u0000");
    }

    @Test
    void deve_aceitar_o_q_no_teto_e_com_os_caracteres_de_padrao() throws Exception {
        // prova: q é texto, não padrão · mata: teto menor; %, _, \ ou ' recusados ou escapados antes do caso de uso
        assertThat(consultaDe(busca().param("q", "%_\\'" + "a".repeat(250))).text())
                .isEqualTo("%_\\'" + "a".repeat(250));
    }

    @Test
    void deve_devolver_a_pagina_com_os_itens_como_o_get_os_mostra() throws Exception {
        // prova: a forma Pagina · mata: lista solta; total da página no lugar do total; item sem version; campo nulo
        // publicado
        mvc.perform(busca()).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(41))
                .andExpect(jsonPath("$.page.totalPages").value(3))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(ID.toString()))
                .andExpect(jsonPath("$.content[0].version").value(7))
                .andExpect(jsonPath("$.content[0].amount.amount").value("10.00"))
                .andExpect(jsonPath("$.content[0].merchantName").doesNotExist())
                .andExpect(jsonPath("$.content[0].categoryId").doesNotExist());
    }
}
