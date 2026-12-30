package com.fintrack.categories.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CategoryRule.MatchField;
import com.fintrack.categories.application.port.in.CategoryRule.MatchType;
import com.fintrack.categories.application.port.in.CategoryRule.Source;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.categories.application.port.in.ListCategoryRules;
import com.fintrack.categories.application.port.in.UpdateCategoryRule;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.categories.application.port.out.CategoryStore;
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

/** M-0051: as regras das regras. O que vai ao banco e à trilha, e o que vira cada recusa. */
@Tag("seguranca")
class RegraDeCategoriaServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final UUID CATEGORIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d");
    private static final UUID OUTRA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e");
    private static final String IP = "203.0.113.7";

    private final CategoryRuleStore regras = mock(CategoryRuleStore.class);
    private final CategoryStore categorias = mock(CategoryStore.class);
    private final TestClock relogio = new TestClock();
    /** Tudo o que aconteceu, na ordem, com «fora:» quando não havia transação. */
    private final List<String> passos = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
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

    private final CategoryRuleService servico = new CategoryRuleService(regras, categorias, evento -> {
        passo("trilha");
        auditados.add(evento);
    }, relogio, transacao);

    private void passo(String nome) {
        passos.add(emTransacao ? nome : "fora:" + nome);
    }

    private void visivel(UUID id, Category.Kind tipo, boolean sistema) {
        when(categorias.lock(ANA, id)).thenAnswer(x -> {
            passo("trava");
            return Optional.of(new Category(id, "Teste", tipo, null, sistema, 0));
        });
    }

    private void gravaPassos() {
        org.mockito.Mockito.doAnswer(x -> {
            passo("insert");
            return null;
        }).when(regras).insert(any(), any(), any());
    }

    private static CategoryRule existente(Source origem) {
        return new CategoryRule(ID, MatchField.MERCHANT, MatchType.EQUALS, "padaria do ze", CATEGORIA, 50, origem, 9);
    }

    private CategoryRule criar(String padrao, UUID categoria) {
        return servico.create(new CreateCategoryRule.Command(ANA, MatchField.DESCRIPTION, MatchType.CONTAINS, padrao,
                categoria, 7, IP));
    }

    private static UpdateCategoryRule.Command edicao(long versao, MatchField campo, MatchType tipo, String padrao,
            UUID categoria, Integer prioridade) {
        return new UpdateCategoryRule.Command(ANA, ID, versao, campo, tipo, padrao, categoria, prioridade, IP);
    }

    private void nadaFoiGravado() {
        verify(regras, never()).insert(any(), any(), any());
        verify(regras, never()).update(any(), any(), any());
        verify(regras, never()).delete(any(), any(), any());
        assertThat(auditados).isEmpty();
    }

    private static void campo(Runnable acao, String campo) {
        assertThatThrownBy(acao::run).isInstanceOfSatisfying(CampoInvalidoException.class,
                e -> assertThat(e.campo()).isEqualTo(campo));
    }

    @Test
    void deve_gravar_o_padrao_normalizado_como_regra_da_pessoa_e_auditar_sem_o_texto() {
        // prova: o que se grava e se audita, na ordem · mata: padrão cru; source LEARNED; version 1; relógio do sistema;
        // id repetido; categoria lida sem trava ou fora da transação; padrão no details
        visivel(CATEGORIA, Category.Kind.EXPENSE, false);
        gravaPassos();
        Instant antes = relogio.instant();

        CategoryRule nova = criar("  Padaria do   ZÉ ", CATEGORIA);
        CategoryRule segunda = criar("Mercado", CATEGORIA);

        assertThat(nova).isEqualTo(new CategoryRule(nova.id(), MatchField.DESCRIPTION, MatchType.CONTAINS,
                "padaria do ze", CATEGORIA, 7, Source.USER, 0));
        assertThat(segunda.id()).isNotNull().isNotEqualTo(nova.id());
        ArgumentCaptor<CategoryRule> gravada = ArgumentCaptor.forClass(CategoryRule.class);
        ArgumentCaptor<Instant> quando = ArgumentCaptor.forClass(Instant.class);
        verify(regras, org.mockito.Mockito.times(2)).insert(org.mockito.ArgumentMatchers.eq(ANA), gravada.capture(),
                quando.capture());
        assertThat(gravada.getAllValues()).containsExactly(nova, segunda);
        assertThat(quando.getAllValues().get(0)).isAfter(antes).isBefore(relogio.instant());
        assertThat(passos).containsExactly("trava", "insert", "trilha", "trava", "insert", "trilha");
        EventoDeAuditoria e = auditados.get(0);
        assertThat(e.acao()).isEqualTo("CATEGORY_RULE_CREATED");
        assertThat(e.tipoDaEntidade()).isEqualTo("category_rule");
        assertThat(List.of(e.ator(), e.idDaEntidade())).containsExactly(ANA, nova.id());
        assertThat(e.ip()).isEqualTo(IP);
        assertThat(String.valueOf(e.detalhes())).doesNotContain("padaria");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "  ÁB  ", "a\u0301b\u0301", "\u0301\u0301\u0301", "   ", ""})
    void deve_recusar_o_padrao_com_menos_de_tres_caracteres_depois_de_normalizar(String padrao) {
        // prova: o mínimo vale sobre o que se compara · mata: contar o texto cru; aceitar vazio, que casa com tudo
        visivel(CATEGORIA, Category.Kind.EXPENSE, false);

        campo(() -> criar(padrao, CATEGORIA), "pattern");
        nadaFoiGravado();
    }

    @Test
    void deve_aceitar_o_padrao_de_tres_caracteres_contando_o_espaco() {
        // prova: o limite é inclusivo · mata: mínimo 4; contar só letras
        visivel(CATEGORIA, Category.Kind.EXPENSE, false);

        assertThat(criar("  a   B ", CATEGORIA).pattern()).isEqualTo("a b");
    }

    @Test
    void deve_recusar_no_category_id_a_categoria_que_a_pessoa_nao_ve() {
        // prova: inexistente, alheia e excluída não vêm da trava · mata: gravar sem conferir; 404; FK virando 500
        campo(() -> criar("padaria", OUTRA), "categoryId");
        nadaFoiGravado();
    }

    @ParameterizedTest
    @ValueSource(strings = {"EXPENSE", "INCOME", "TRANSFER"})
    void deve_aceitar_categoria_do_sistema_de_qualquer_tipo(String tipo) {
        // prova: G3 · mata: regra só para as da pessoa; filtro por kind
        visivel(CATEGORIA, Category.Kind.valueOf(tipo), true);

        assertThat(criar("padaria", CATEGORIA).categoryId()).isEqualTo(CATEGORIA);
    }

    @Test
    void deve_deixar_passar_o_conflito_de_regra_repetida_sem_auditar() {
        // prova: a repetida é 409 e não vira registro · mata: auditar antes de gravar; engolir o conflito
        visivel(CATEGORIA, Category.Kind.EXPENSE, false);
        org.mockito.Mockito.doThrow(new ConflitoException()).when(regras).insert(any(), any(), any());

        assertThatThrownBy(() -> criar("padaria", CATEGORIA)).isInstanceOf(ConflitoException.class);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_mudar_so_o_campo_enviado_e_tornar_a_aprendida_uma_regra_da_pessoa() {
        // prova: PATCH parcial, versão do If-Match e G2 · mata: campo ausente virando nulo ou padrão; source mantido;
        // versão lida do banco no lugar da pedida; trava de categoria sem categoria no pedido
        when(regras.find(ANA, ID)).thenReturn(Optional.of(existente(Source.LEARNED)));
        CategoryRule gravada = new CategoryRule(ID, MatchField.MERCHANT, MatchType.EQUALS, "padaria do ze", CATEGORIA,
                3, Source.USER, 8);
        when(regras.update(any(), any(), any())).thenReturn(Optional.of(gravada));

        assertThat(servico.update(edicao(7, null, null, null, null, 3))).isEqualTo(gravada);

        verify(regras).update(org.mockito.ArgumentMatchers.eq(ANA), org.mockito.ArgumentMatchers.eq(new CategoryRule(ID,
                MatchField.MERCHANT, MatchType.EQUALS, "padaria do ze", CATEGORIA, 3, Source.USER, 7)), any());
        verify(categorias, never()).lock(any(), any());
        assertThat(auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("CATEGORY_RULE_UPDATED");
            assertThat(e.tipoDaEntidade()).isEqualTo("category_rule");
            assertThat(e.idDaEntidade()).isEqualTo(ID);
            assertThat(e.detalhes()).isEqualTo(Map.of("fields", List.of("priority")));
        });
        assertThat(passos).containsExactly("trilha");
    }

    @Test
    void deve_trocar_todos_os_campos_com_a_categoria_travada_e_o_padrao_normalizado() {
        // prova: cada campo chega ao banco · mata: um campo ignorado; padrão cru no PATCH; categoria sem trava
        when(regras.find(ANA, ID)).thenReturn(Optional.of(existente(Source.USER)));
        visivel(OUTRA, Category.Kind.EXPENSE, false);
        when(regras.update(any(), any(), any())).thenAnswer(x -> {
            passo("update");
            return Optional.of(x.getArgument(1));
        });

        servico.update(edicao(9, MatchField.DESCRIPTION, MatchType.STARTS_WITH, " Café  X ", OUTRA, 0));

        verify(regras).update(org.mockito.ArgumentMatchers.eq(ANA), org.mockito.ArgumentMatchers.eq(new CategoryRule(ID,
                MatchField.DESCRIPTION, MatchType.STARTS_WITH, "cafe x", OUTRA, 0, Source.USER, 9)), any());
        assertThat(passos).containsExactly("trava", "update", "trilha");
        assertThat(auditados.get(0).detalhes()).isEqualTo(
                Map.of("fields", List.of("matchField", "matchType", "pattern", "categoryId", "priority")));
    }

    @Test
    void deve_recusar_na_edicao_a_categoria_invisivel_e_o_padrao_curto() {
        // prova: o PATCH confere o mesmo que o POST · mata: validar só na criação
        when(regras.find(ANA, ID)).thenReturn(Optional.of(existente(Source.USER)));

        campo(() -> servico.update(edicao(9, null, null, null, OUTRA, null)), "categoryId");
        campo(() -> servico.update(edicao(9, null, null, " Á ", null, null)), "pattern");
        nadaFoiGravado();
    }

    @Test
    void deve_dar_404_na_regra_ausente_antes_de_olhar_a_categoria() {
        // prova: alheia ou excluída é 404, com ou sem corpo válido · mata: 400 pela categoria antes do 404; excluir sem
        // conferir
        assertThatThrownBy(() -> servico.update(edicao(0, null, null, null, OUTRA, null)))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.delete(new DeleteCategoryRule.Command(ANA, ID, IP)))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        nadaFoiGravado();
    }

    @Test
    void deve_dar_409_sem_auditar_quando_a_versao_ficou_para_tras() {
        // prova: zero linhas é conflito · mata: 200 sem gravar
        when(regras.find(ANA, ID)).thenReturn(Optional.of(existente(Source.USER)));
        when(regras.update(any(), any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.update(edicao(3, null, null, null, null, 1)))
                .isInstanceOf(ConflitoException.class);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_excluir_e_auditar_na_mesma_transacao() {
        // prova: o DELETE · mata: sem trilha; trilha fora da transação; apagar de outro dono
        when(regras.find(ANA, ID)).thenReturn(Optional.of(existente(Source.LEARNED)));
        org.mockito.Mockito.doAnswer(x -> {
            passo("delete");
            return null;
        }).when(regras).delete(org.mockito.ArgumentMatchers.eq(ANA), org.mockito.ArgumentMatchers.eq(ID), any());

        servico.delete(new DeleteCategoryRule.Command(ANA, ID, IP));

        assertThat(passos).containsExactly("delete", "trilha");
        assertThat(auditados.get(0).acao()).isEqualTo("CATEGORY_RULE_DELETED");
        assertThat(auditados.get(0).idDaEntidade()).isEqualTo(ID);
    }

    @Test
    void deve_listar_a_pagina_com_o_total_do_dono() {
        // prova: a lista · mata: total igual ao tamanho da página
        PedidoDePagina pedido = new PedidoDePagina(1, 2, "priority", PedidoDePagina.Direcao.ASC);
        when(regras.page(ANA, pedido)).thenReturn(List.of(existente(Source.USER)));
        when(regras.count(ANA)).thenReturn(3L);

        assertThat(servico.list(new ListCategoryRules.Query(ANA, pedido)))
                .isEqualTo(Pagina.de(List.of(existente(Source.USER)), pedido, 3));
    }

    @Test
    void deve_contar_o_par_substituto_como_um_caractere_no_minimo() {
        // prova: o mínimo de 3 é em code points · mata: «length() < 3»
        visivel(CATEGORIA, Category.Kind.EXPENSE, false);

        campo(() -> criar("\ud83d\ude00a", CATEGORIA), "pattern");
        nadaFoiGravado();
    }
}
