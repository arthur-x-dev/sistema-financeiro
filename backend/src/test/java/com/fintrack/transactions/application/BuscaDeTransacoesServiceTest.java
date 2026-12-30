package com.fintrack.transactions.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.FindCategory;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionSearch;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UserProfile;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

/** M-0050: os dias viram instantes no fuso do perfil, e a posse do id filtrado só se confere sem resultado. */
class BuscaDeTransacoesServiceTest {

    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final UUID CATEGORIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000004");
    private static final PedidoDePagina PEDIDO = new PedidoDePagina(0, 2, "bookedAt", PedidoDePagina.Direcao.DESC);

    private final TransactionSearch transacoes = mock(TransactionSearch.class);
    private final FindAccount contas = mock(FindAccount.class);
    private final FindCategory categorias = mock(FindCategory.class);
    private final FindProfile perfis = mock(FindProfile.class);
    private final SearchTransactions busca = new TransactionSearchService(transacoes, contas, categorias, perfis);

    private void noFuso(String fuso) {
        when(perfis.find(DONO)).thenReturn(Optional.of(new UserProfile(DONO, "test@exemplo.com", "Teste",
                List.of("USER"), "pt-BR", fuso, 0)));
    }

    private static SearchTransactions.Query consulta(LocalDate de, LocalDate ate, UUID conta, UUID categoria) {
        return new SearchTransactions.Query(DONO, PEDIDO, de, ate, conta, categoria, null, null, null, null, null, null);
    }

    /** O filtro que chegou ao banco: o mesmo na contagem e, quando há o que ler, na página. */
    private TransactionSearch.Filter filtroDe(SearchTransactions.Query consulta) {
        ArgumentCaptor<TransactionSearch.Filter> contado = ArgumentCaptor.forClass(TransactionSearch.Filter.class);
        ArgumentCaptor<TransactionSearch.Filter> lido = ArgumentCaptor.forClass(TransactionSearch.Filter.class);
        when(transacoes.count(org.mockito.ArgumentMatchers.eq(DONO), org.mockito.ArgumentMatchers.any()))
                .thenReturn(1L);
        busca.search(consulta);
        verify(transacoes).count(org.mockito.ArgumentMatchers.eq(DONO), contado.capture());
        verify(transacoes).find(org.mockito.ArgumentMatchers.eq(DONO), lido.capture(),
                org.mockito.ArgumentMatchers.eq(PEDIDO));
        assertThat(lido.getValue()).isEqualTo(contado.getValue());
        return lido.getValue();
    }

    @ParameterizedTest
    @CsvSource({
        "America/Sao_Paulo, 2026-01-10, 2026-01-10T03:00:00Z, 2026-01-11T03:00:00Z",
        // o relógio pula a meia-noite: o dia começa à 1 h e dura 23 h
        "America/Sao_Paulo, 2018-11-04, 2018-11-04T03:00:00Z, 2018-11-05T02:00:00Z",
        // o relógio volta: o dia dura 25 h
        "America/Sao_Paulo, 2019-02-16, 2019-02-16T02:00:00Z, 2019-02-17T03:00:00Z",
        "Asia/Kathmandu, 2026-01-10, 2026-01-09T18:15:00Z, 2026-01-10T18:15:00Z",
        "Pacific/Kiritimati, 2026-01-10, 2026-01-09T10:00:00Z, 2026-01-10T10:00:00Z"})
    void deve_trocar_o_dia_pelo_intervalo_do_fuso_da_pessoa(String fuso, LocalDate dia, Instant inicio,
            Instant fim) {
        // prova: D5, com o fim exclusivo no começo do dia seguinte · mata: fuso fixo ou UTC; deslocamento de hoje
        // aplicado a data antiga; início + 24 h; to sem o dia inteiro
        noFuso(fuso);

        TransactionSearch.Filter filtro = filtroDe(consulta(dia, dia, null, null));

        assertThat(filtro.from()).isEqualTo(inicio);
        assertThat(filtro.before()).isEqualTo(fim);
        verify(perfis, times(1)).find(DONO);
    }

    @Test
    void deve_aceitar_so_um_dos_dias() {
        // prova: intervalo aberto · mata: to igual a from quando falta; NullPointerException
        noFuso("America/Sao_Paulo");

        TransactionSearch.Filter so = filtroDe(consulta(LocalDate.of(2026, 1, 10), null, null, null));

        assertThat(so.from()).isEqualTo(Instant.parse("2026-01-10T03:00:00Z"));
        assertThat(so.before()).isNull();
    }

    @Test
    void deve_aceitar_so_o_dia_final() {
        // prova: intervalo aberto do outro lado · mata: from preenchido; fim sem somar o dia
        noFuso("America/Sao_Paulo");

        TransactionSearch.Filter so = filtroDe(consulta(null, LocalDate.of(2026, 1, 10), null, null));

        assertThat(so.from()).isNull();
        assertThat(so.before()).isEqualTo(Instant.parse("2026-01-11T03:00:00Z"));
    }

    @Test
    void deve_levar_os_outros_filtros_ao_banco_sem_mudar() {
        // prova: nada se perde entre as portas · mata: filtro esquecido ou trocado na montagem
        SearchTransactions.Query consulta = new SearchTransactions.Query(DONO, PEDIDO, null, null, CONTA, CATEGORIA,
                new BigDecimal("1.00"), new BigDecimal("2.00"), "test-texto", Transaction.Status.PENDING,
                Direction.CREDIT, "test-tag");

        assertThat(filtroDe(consulta)).isEqualTo(new TransactionSearch.Filter(null, null, CONTA, CATEGORIA,
                new BigDecimal("1.00"), new BigDecimal("2.00"), "test-texto", Transaction.Status.PENDING,
                Direction.CREDIT, "test-tag"));
        // prova: B18, o resultado já prova que os ids são da pessoa · mata: conferir a posse antes de buscar
        verifyNoInteractions(contas, categorias);
    }

    @Test
    void deve_montar_a_pagina_com_o_total_da_contagem() {
        // prova: page.* · mata: total igual ao tamanho da página; pedido trocado
        Transaction uma = new Transaction(UUID.randomUUID(), CONTA, Money.of("1.00", "BRL"), Direction.DEBIT,
                Transaction.Status.POSTED, Instant.parse("2026-01-10T12:00:00Z"), "Teste", null, null,
                Transaction.CategorySource.NONE, Transaction.Origin.MANUAL, null, false,
                Instant.parse("2026-01-15T12:00:00Z"), 0, List.of(), null, null, null);
        when(transacoes.count(org.mockito.ArgumentMatchers.eq(DONO), org.mockito.ArgumentMatchers.any()))
                .thenReturn(5L);
        when(transacoes.find(org.mockito.ArgumentMatchers.eq(DONO), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(PEDIDO))).thenReturn(List.of(uma));

        Pagina<Transaction> pagina = busca.search(consulta(null, null, null, null));

        assertThat(pagina.content()).containsExactly(uma);
        assertThat(pagina.page()).isEqualTo(new Pagina.Metadados(0, 2, 5, 3));
    }

    @Test
    void deve_recusar_a_conta_ou_a_categoria_que_a_pessoa_nao_ve_quando_nada_sai() {
        // prova: regra 2 da fase, id no filtro · mata: lista vazia para id alheio; campo errado
        assertThatThrownBy(() -> busca.search(consulta(null, null, CONTA, null)))
                .isInstanceOfSatisfying(CampoInvalidoException.class,
                        e -> assertThat(e.campo()).isEqualTo("accountId"));
        assertThatThrownBy(() -> busca.search(consulta(null, null, null, CATEGORIA)))
                .isInstanceOfSatisfying(CampoInvalidoException.class,
                        e -> assertThat(e.campo()).isEqualTo("categoryId"));
    }

    @Test
    void deve_devolver_a_lista_vazia_para_a_conta_e_a_categoria_da_pessoa_sem_resultado() {
        // prova: vazio não é erro · mata: 400 sempre que o total é zero; a busca conferir a categoria por
        // LockCategory, que a travaria (select for share) numa leitura
        when(contas.find(DONO, CONTA)).thenReturn(Optional.of(new AccountView(CONTA, AccountType.CASH, "Teste", null,
                null, Money.of("0.00", "BRL"), Money.of("0.00", "BRL"), null, null, null,
                Instant.parse("2026-01-15T12:00:00Z"), 0)));
        when(categorias.find(DONO, CATEGORIA)).thenReturn(Optional.of(new Category(CATEGORIA, "Teste",
                Category.Kind.EXPENSE, null, false, 0)));

        Pagina<Transaction> pagina = busca.search(consulta(null, null, CONTA, CATEGORIA));

        assertThat(pagina.content()).isEmpty();
        assertThat(pagina.page().totalElements()).isZero();
    }

    @Test
    void deve_manter_o_texto_e_os_valores_fora_do_toString() {
        // prova: q e valores são dado da pessoa · mata: toString gerado pelo record, na consulta ou no filtro
        var consulta = new SearchTransactions.Query(DONO, PEDIDO, null, null, null, null, new BigDecimal("4321.99"),
                null, "test-texto-reservado", null, null, "test-tag-reservada");
        var filtro = new TransactionSearch.Filter(null, null, null, null, null, new BigDecimal("4321.99"),
                "test-texto-reservado", null, null, "test-tag-reservada");

        assertThat(consulta.toString() + filtro).doesNotContain("test-texto-reservado", "4321", "test-tag-reservada");
    }
}
