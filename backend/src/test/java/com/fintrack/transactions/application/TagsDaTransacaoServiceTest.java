package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.GASTO;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.application.port.out.TagSearch;
import com.fintrack.transactions.domain.Direction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** M-0053: o que o serviço faz com as tags, sobre as portas em memória. */
class TagsDaTransacaoServiceTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T02:00:00Z");
    private static final String IP = "203.0.113.7";

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private Transaction lancado(String... tags) {
        return servico.create(new CreateTransaction.Command(ANA, MENOR, Money.of("10.00", "BRL"), Direction.DEBIT,
                Instant.parse("2026-03-02T15:00:00Z"), "Teste", null, null, null, false, List.of(tags),
                        null, null, IP));
    }

    private static UpdateTransaction.Command edicao(Transaction t, long versao, String nota, List<String> tags) {
        return new UpdateTransaction.Command(ANA, t.id(), versao, null, null, null, null, null, null, null, nota,
                null, Set.of(), tags, IP);
    }

    @Test
    void deve_gravar_as_tags_depois_do_saldo_dentro_da_transacao_e_devolver_o_que_ficou_gravado() {
        // prova: ordem de trava (linha, conta, tag) e a resposta com a grafia do banco · mata: tag antes do saldo;
        // fora da transação; devolver a lista enviada
        Transaction criada = lancado("beta", "Alfa", "BETA");

        assertThat(criada.tags()).containsExactly("Alfa", "beta");
        assertThat(livro.linhas.get(criada.id()).tags()).containsExactly("Alfa", "beta");
        assertThat(livro.passos).containsSubsequence("linha", "saldo:" + MENOR, "tags").doesNotContain("fora:tags");
    }

    @Test
    void deve_trocar_so_as_tags_subindo_a_versao_sem_mexer_no_saldo_e_auditar_o_nome_do_campo() {
        // prova: PATCH só de tags · mata: sem subir a versão; mover saldo; texto na trilha; resposta com as antigas
        Transaction criada = lancado("antiga");
        livro.passos.clear();
        livro.auditados.clear();

        Transaction editada = servico.update(edicao(criada, 0, null, List.of("test-tag-nova")));

        assertThat(editada.tags()).containsExactly("test-tag-nova");
        assertThat(editada.version()).isEqualTo(1);
        assertThat(livro.passos).containsSubsequence("linha", "tags").noneMatch(p -> p.contains("saldo"))
                .doesNotContain("fora:linha", "fora:tags");
        assertThat(livro.auditados).singleElement()
                .satisfies(e -> assertThat(e.detalhes()).isEqualTo(Map.of("fields", List.of("tags"))));
    }

    @Test
    void deve_manter_as_tags_sem_o_campo_e_limpar_com_a_lista_vazia() {
        // prova: ausente e vazio são coisas diferentes · mata: ausente limpando; vazio ignorado
        Transaction criada = lancado("fica");
        livro.passos.clear();

        assertThat(servico.update(edicao(criada, 0, "Teste", null)).tags()).containsExactly("fica");
        assertThat(livro.passos).doesNotContain("tags");
        assertThat(servico.update(edicao(criada, 1, null, List.of())).tags()).isEmpty();
        assertThat(livro.linhas.get(criada.id()).tags()).isEmpty();
    }

    @Test
    void deve_recusar_a_versao_velha_sem_tocar_nas_tags() {
        // prova: a pré-condição vale para as tags · mata: gravar as tags antes de conferir a versão
        Transaction criada = lancado("fica");
        livro.passos.clear();

        assertThatThrownBy(() -> servico.update(edicao(criada, 9, null, List.of("outra"))))
                .isInstanceOf(ConflitoException.class);

        assertThat(livro.passos).doesNotContain("tags", "fora:tags");
    }

    @Test
    void deve_devolver_as_tags_na_correcao_da_categoria() {
        // prova: a correção não perde as tags · mata: a transação remontada sem elas
        Transaction criada = lancado("fica");

        Transaction corrigida = servico.categorize(new CategorizeTransaction.Command(ANA, criada.id(), 0, GASTO, IP));

        assertThat(corrigida.tags()).containsExactly("fica");
    }

    @Test
    void deve_listar_as_tags_contando_antes_e_sem_buscar_quando_nao_ha_nenhuma() {
        // prova: a página e o total são os da porta, do dono pedido · mata: busca trocada pela lista vazia; total
        // ignorado; busca com total zero
        TagSearch busca = mock(TagSearch.class);
        UUID comTags = UUID.randomUUID();
        UUID semTags = UUID.randomUUID();
        PedidoDePagina pedido = PedidoDePagina.de(1, 2, null, Set.of());
        when(busca.count(comTags)).thenReturn(3L);
        when(busca.find(comTags, pedido)).thenReturn(List.of("gama"));

        Pagina<String> pagina = new TagListService(busca).list(comTags, pedido);
        Pagina<String> vazia = new TagListService(busca).list(semTags, pedido);

        assertThat(pagina.content()).containsExactly("gama");
        assertThat(pagina.page().totalElements()).isEqualTo(3);
        assertThat(pagina.page().number()).isEqualTo(1);
        assertThat(vazia.content()).isEmpty();
        assertThat(vazia.page().totalElements()).isZero();
        verify(busca, never()).find(semTags, pedido);
    }
}
