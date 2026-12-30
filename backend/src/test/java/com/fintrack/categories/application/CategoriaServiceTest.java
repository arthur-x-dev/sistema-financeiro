package com.fintrack.categories.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.ListCategories;
import com.fintrack.categories.application.port.in.RenameCategory;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.categories.domain.event.CategoryDeleted;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.testsupport.TestClock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0048: as regras das categorias. O que vai ao banco, à trilha e ao evento, e o que vira cada recusa. */
@Tag("seguranca")
class CategoriaServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final UUID PAI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d");
    private static final String IP = "203.0.113.7";

    private final CategoryStore categorias = mock(CategoryStore.class);
    private final TestClock relogio = new TestClock();
    /** Tudo o que aconteceu, na ordem, com «fora:» quando não havia transação. */
    private final List<String> passos = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Object> publicados = new ArrayList<>();
    private boolean emTransacao;

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                emTransacao = false;
            }
        }
    };

    private final CategoryService servico = new CategoryService(categorias, evento -> {
        passo("trilha");
        auditados.add(evento);
    }, relogio, transacao, evento -> {
        passo("evento");
        publicados.add(evento);
    });

    private void passo(String nome) {
        passos.add(emTransacao ? nome : "fora:" + nome);
    }

    private static Category categoria(UUID id, Category.Kind kind, UUID pai, boolean sistema) {
        return new Category(id, "Teste", kind, pai, sistema, sistema ? 0 : 4);
    }

    /** A categoria visível a Ana, com ou sem a trava. */
    private void existe(Category c) {
        when(categorias.find(ANA, c.id())).thenReturn(Optional.of(c));
        when(categorias.lock(ANA, c.id())).thenAnswer(x -> {
            passo("trava");
            return Optional.of(c);
        });
    }

    private void nadaFoiGravado() {
        verify(categorias, never()).insert(any(), any(), any());
        verify(categorias, never()).rename(any(), any(), anyLong(), any(), any());
        verify(categorias, never()).delete(any(), any(), any());
        assertThat(auditados).isEmpty();
        assertThat(publicados).isEmpty();
    }

    private Category criar(String nome, Category.Kind kind, UUID pai) {
        return servico.create(new CreateCategory.Command(ANA, nome, kind, pai, IP));
    }

    @Test
    void deve_gravar_a_raiz_com_id_novo_versao_zero_e_a_hora_do_relogio_e_auditar_sem_o_nome() {
        // prova: o que se grava e se audita · mata: system=true; version 1; relógio do sistema; nome no details; trilha
        // fora da transação; id repetido
        Instant antes = relogio.instant();

        Category nova = criar("Pets", Category.Kind.EXPENSE, null);
        Category outra = criar("Casa", Category.Kind.INCOME, null);

        ArgumentCaptor<Category> gravada = ArgumentCaptor.forClass(Category.class);
        ArgumentCaptor<Instant> quando = ArgumentCaptor.forClass(Instant.class);
        verify(categorias, org.mockito.Mockito.times(2)).insert(org.mockito.ArgumentMatchers.eq(ANA),
                gravada.capture(), quando.capture());
        assertThat(gravada.getAllValues()).containsExactly(nova, outra);
        assertThat(nova).isEqualTo(new Category(nova.id(), "Pets", Category.Kind.EXPENSE, null, false, 0));
        assertThat(outra.id()).isNotNull().isNotEqualTo(nova.id());
        assertThat(quando.getAllValues().get(0)).isAfter(antes).isBefore(relogio.instant());
        EventoDeAuditoria e = auditados.get(0);
        assertThat(e.acao()).isEqualTo("CATEGORY_CREATED");
        assertThat(e.tipoDaEntidade()).isEqualTo("category");
        assertThat(List.of(e.ator(), e.idDaEntidade())).containsExactly(ANA, nova.id());
        assertThat(e.ip()).isEqualTo(IP);
        assertThat(String.valueOf(e.detalhes())).doesNotContain("Pets");
        assertThat(passos).containsExactly("trilha", "trilha");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_travar_o_pai_antes_de_gravar_a_filha(boolean paiDoSistema) {
        // prova: o pai do sistema e o da pessoa servem; a leitura é a travada, na transação · mata: só find (corrida
        // com a exclusão); trava fora da transação; recusar pai do sistema
        existe(categoria(PAI, Category.Kind.EXPENSE, null, paiDoSistema));
        org.mockito.Mockito.doAnswer(x -> {
            passo("insert");
            return null;
        }).when(categorias).insert(any(), any(), any());

        Category filha = criar("Ração", Category.Kind.EXPENSE, PAI);

        assertThat(filha.parentId()).isEqualTo(PAI);
        assertThat(passos.indexOf("insert")).isNotNegative();
        if (!paiDoSistema) {
            assertThat(passos).containsExactly("trava", "insert", "trilha");
        }
    }

    @Test
    void deve_recusar_no_parent_id_o_pai_ausente_o_que_ja_tem_pai_e_o_de_outro_tipo() {
        // prova: um nível e o mesmo kind · mata: cada uma das três conferências, sozinha
        recusaDoPai(Category.Kind.EXPENSE);
        existe(categoria(PAI, Category.Kind.EXPENSE, ID, false));
        recusaDoPai(Category.Kind.EXPENSE);
        existe(categoria(PAI, Category.Kind.INCOME, null, false));
        recusaDoPai(Category.Kind.EXPENSE);
        nadaFoiGravado();
    }

    private void recusaDoPai(Category.Kind kind) {
        assertThatThrownBy(() -> criar("X", kind, PAI)).isInstanceOfSatisfying(CampoInvalidoException.class,
                e -> assertThat(e.campo()).isEqualTo("parentId"));
    }

    @Test
    void deve_recusar_no_kind_a_transferencia() {
        // prova: TRANSFER é só do sistema · mata: aceitar TRANSFER
        assertThatThrownBy(() -> criar("X", Category.Kind.TRANSFER, null)).isInstanceOfSatisfying(
                CampoInvalidoException.class, e -> assertThat(e.campo()).isEqualTo("kind"));
        nadaFoiGravado();
    }

    @Test
    void deve_deixar_passar_o_conflito_de_nome_sem_auditar() {
        // prova: nome repetido é 409 e não vira registro · mata: auditar antes de gravar; engolir o conflito
        org.mockito.Mockito.doThrow(new ConflitoException()).when(categorias).insert(any(), any(), any());

        assertThatThrownBy(() -> criar("Pets", Category.Kind.EXPENSE, null)).isInstanceOf(ConflitoException.class);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_renomear_com_a_versao_e_auditar_o_nome_do_campo() {
        // prova: versão do If-Match e hora do relógio vão ao banco; details só com o campo · mata: versão lida do banco
        // no lugar da pedida; valor no details
        existe(categoria(ID, Category.Kind.EXPENSE, null, false));
        Category depois = new Category(ID, "Nova", Category.Kind.EXPENSE, null, false, 8);
        when(categorias.rename(org.mockito.ArgumentMatchers.eq(ANA), org.mockito.ArgumentMatchers.eq(ID),
                org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.eq("Nova"), any()))
                .thenReturn(Optional.of(depois));

        assertThat(servico.rename(new RenameCategory.Command(ANA, ID, 7, "Nova", IP))).isEqualTo(depois);

        assertThat(auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("CATEGORY_UPDATED");
            assertThat(e.idDaEntidade()).isEqualTo(ID);
            assertThat(e.detalhes()).isEqualTo(Map.of("fields", List.of("name")));
        });
        assertThat(passos).endsWith("trilha").doesNotContain("fora:trilha");
    }

    @Test
    void deve_dar_409_sem_auditar_quando_a_versao_ficou_para_tras() {
        // prova: zero linhas é conflito · mata: 200 sem gravar
        existe(categoria(ID, Category.Kind.EXPENSE, null, false));
        when(categorias.rename(any(), any(), anyLong(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.rename(new RenameCategory.Command(ANA, ID, 3, "Nova", IP)))
                .isInstanceOf(ConflitoException.class);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_recusar_editar_e_excluir_a_ausente_com_404_e_a_do_sistema_com_409() {
        // prova: alheia ou excluída é 404 antes de qualquer conferência; sistema é 409 · mata: trocar os dois; gravar
        assertThatThrownBy(() -> servico.rename(new RenameCategory.Command(ANA, ID, 0, "Nova", IP)))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.delete(new DeleteCategory.Command(ANA, ID, IP)))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        existe(categoria(ID, Category.Kind.EXPENSE, null, true));
        assertThatThrownBy(() -> servico.rename(new RenameCategory.Command(ANA, ID, 0, "Nova", IP)))
                .isInstanceOf(ConflitoException.class);
        assertThatThrownBy(() -> servico.delete(new DeleteCategory.Command(ANA, ID, IP)))
                .isInstanceOf(ConflitoException.class);
        nadaFoiGravado();
    }

    @Test
    void deve_recusar_excluir_quem_tem_subcategoria_viva() {
        // prova: 409 sem evento · mata: excluir o pai; publicar antes de conferir
        existe(categoria(ID, Category.Kind.EXPENSE, null, false));
        when(categorias.hasChildren(ANA, ID)).thenReturn(true);

        assertThatThrownBy(() -> servico.delete(new DeleteCategory.Command(ANA, ID, IP)))
                .isInstanceOf(ConflitoException.class);
        nadaFoiGravado();
    }

    @Test
    void deve_travar_conferir_excluir_publicar_e_auditar_na_mesma_transacao() {
        // prova: a ordem que fecha a corrida e o evento da D9 · mata: procurar filhas antes da trava; sem evento;
        // evento depois do commit; evento sem o dono
        existe(categoria(ID, Category.Kind.EXPENSE, null, false));
        when(categorias.hasChildren(ANA, ID)).thenAnswer(x -> {
            passo("filhas");
            return false;
        });
        org.mockito.Mockito.doAnswer(x -> {
            passo("delete");
            return null;
        }).when(categorias).delete(org.mockito.ArgumentMatchers.eq(ANA), org.mockito.ArgumentMatchers.eq(ID), any());

        servico.delete(new DeleteCategory.Command(ANA, ID, IP));

        assertThat(passos).startsWith("trava", "filhas", "delete").containsExactlyInAnyOrder("trava", "filhas",
                "delete", "evento", "trilha");
        assertThat(publicados).containsExactly(new CategoryDeleted(ANA, ID));
        assertThat(auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("CATEGORY_DELETED");
            assertThat(e.idDaEntidade()).isEqualTo(ID);
        });
    }

    @Test
    void deve_montar_a_pagina_com_os_itens_e_o_total_do_filtro_sem_auditar() {
        // prova: itens e total vêm do mesmo filtro · mata: total sem o kind; total do tamanho da página
        PedidoDePagina pedido = new PedidoDePagina(1, 2, "name", PedidoDePagina.Direcao.DESC);
        List<Category> itens = List.of(categoria(ID, Category.Kind.INCOME, null, false));
        when(categorias.page(ANA, Category.Kind.INCOME, pedido)).thenReturn(itens);
        when(categorias.count(ANA, Category.Kind.INCOME)).thenReturn(5L);

        Pagina<Category> r = servico.list(new ListCategories.Query(ANA, pedido, Category.Kind.INCOME));

        assertThat(r).isEqualTo(Pagina.de(itens, pedido, 5));
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_entregar_na_consulta_o_que_o_armazenamento_ve() {
        // prova: a porta da M-0049 · mata: sempre vazio
        existe(categoria(ID, Category.Kind.EXPENSE, null, false));

        assertThat(servico.find(ANA, ID)).contains(categoria(ID, Category.Kind.EXPENSE, null, false));
        assertThat(servico.find(ANA, PAI)).isEmpty();
    }
}
