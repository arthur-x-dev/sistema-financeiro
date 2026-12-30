package com.fintrack.categories.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CategoryRule.MatchField;
import com.fintrack.categories.application.port.in.CategoryRule.MatchType;
import com.fintrack.categories.application.port.in.CategoryRule.Source;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.categories.application.port.out.CategoryStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * M-0051 e M-0052: qual categoria um texto recebe. Os padrões chegam do banco já normalizados; o texto, como veio. A
 * categoria é de gasto salvo quando o caso diz outra coisa.
 */
@Tag("seguranca")
class CategorizadorTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    private final CategoryRuleStore regras = mock(CategoryRuleStore.class);
    private final CategoryStore categorias = mock(CategoryStore.class);
    private final CategorizationService motor = new CategorizationService(regras, categorias);
    /** O que a categoria de cada regra é; as que não estão aqui são de gasto. */
    private final Map<UUID, Category.Kind> tipos = new HashMap<>();
    private final List<UUID> excluidas = new ArrayList<>();

    @BeforeEach
    void categoriasVivas() {
        when(categorias.share(eq(ANA), any())).thenAnswer(chamada -> {
            UUID id = chamada.getArgument(1);
            return excluidas.contains(id) ? Optional.empty() : Optional.of(new Category(id, "Teste",
                    tipos.getOrDefault(id, Category.Kind.EXPENSE), null, false, 0));
        });
    }

    private static CategoryRule regra(int id, MatchField campo, MatchType tipo, String padrao, int prioridade,
            Source origem) {
        return new CategoryRule(new UUID(0, id), campo, tipo, padrao, new UUID(1, id), prioridade, origem, 0);
    }

    private static CategoryRule contem(int id, String padrao) {
        return regra(id, MatchField.DESCRIPTION, MatchType.CONTAINS, padrao, 100, Source.USER);
    }

    private Optional<Categorizer.Match> categorizar(String estabelecimento, String descricao) {
        return motor.categorize(new Categorizer.Text(ANA, estabelecimento, descricao), Category.Kind.EXPENSE);
    }

    private void ha(CategoryRule... lista) {
        when(regras.all(ANA)).thenReturn(List.of(lista));
    }

    @ParameterizedTest
    @CsvSource({
        "EQUALS,padaria do ze,true",
        "EQUALS,padaria,false",
        "STARTS_WITH,padaria,true",
        "STARTS_WITH,do ze,false",
        "CONTAINS,do ze,true",
        "CONTAINS,mercado,false"})
    void deve_comparar_o_texto_normalizado_conforme_o_tipo(MatchType tipo, String padrao, boolean casa) {
        // prova: os três tipos sobre o texto normalizado · mata: texto cru comparado; EQUALS como contains;
        // STARTS_WITH como contains ou endsWith
        ha(regra(1, MatchField.DESCRIPTION, tipo, padrao, 100, Source.USER));

        assertThat(categorizar(null, "  PADARIA\u00a0 do   ZÉ ").isPresent()).isEqualTo(casa);
    }

    @Test
    void deve_comparar_cada_regra_so_com_o_campo_dela_e_devolver_a_regra_que_venceu() {
        // prova: MERCHANT não olha a descrição nem o contrário; sem estabelecimento, a regra dele não casa; o que volta
        // · mata: os dois campos concatenados; campo trocado; NPE no estabelecimento nulo; source ou id trocado
        ha(regra(1, MatchField.MERCHANT, MatchType.CONTAINS, "ifood", 100, Source.LEARNED));

        assertThat(categorizar("IFOOD*Lanche", "compra")).contains(
                new Categorizer.Match(new UUID(1, 1), new UUID(0, 1), Source.LEARNED));
        assertThat(categorizar(null, "ifood")).isEmpty();
        assertThat(categorizar("outro", "ifood")).isEmpty();

        ha(contem(2, "ifood"));
        assertThat(categorizar("ifood", "compra")).isEmpty();
        assertThat(categorizar(null, "pix ifood")).map(Categorizer.Match::ruleId).contains(new UUID(0, 2));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "50%|500 reais|compra 50% off",
        "a_c|abc|x a_c y",
        "\\d+|123|x \\d+ y",
        ".*x|qualquer x|a .*x",
        "[ab]|a|x [ab]"})
    void deve_tratar_coringa_de_like_e_de_regex_como_texto(String padrao, String naoCasa, String casa) {
        // prova: sem LIKE e sem regex · mata: «like» com o padrão cru; String.matches ou Pattern do padrão
        ha(contem(1, padrao));

        assertThat(categorizar(null, naoCasa)).isEmpty();
        assertThat(categorizar(null, casa)).isPresent();
    }

    private void vence(CategoryRule esperada, CategoryRule... outras) {
        List<CategoryRule> lista = new ArrayList<>(Arrays.asList(outras));
        lista.add(esperada);
        for (int volta = 0; volta < 2; volta++) {
            when(regras.all(ANA)).thenReturn(List.copyOf(lista));
            assertThat(categorizar("loja abcdef", "loja abcdef")).map(Categorizer.Match::ruleId)
                    .contains(esperada.id());
            Collections.reverse(lista);
        }
    }

    @Test
    void deve_preferir_a_da_pessoa_a_aprendida_antes_de_olhar_a_prioridade() {
        // prova: USER sobre LEARNED (D10) · mata: prioridade ou comprimento antes da origem; ordem em que vieram
        vence(regra(9, MatchField.DESCRIPTION, MatchType.CONTAINS, "loj", 1000, Source.USER),
                regra(1, MatchField.MERCHANT, MatchType.EQUALS, "loja abcdef", 0, Source.LEARNED));
    }

    @Test
    void deve_preferir_a_menor_prioridade_antes_do_padrao_mais_longo() {
        // prova: prioridade em segundo · mata: maior número vence; comprimento antes da prioridade
        vence(regra(9, MatchField.DESCRIPTION, MatchType.CONTAINS, "loj", 1, Source.USER),
                regra(1, MatchField.DESCRIPTION, MatchType.CONTAINS, "loja abcdef", 2, Source.USER));
    }

    @Test
    void deve_preferir_o_padrao_mais_longo_antes_do_id() {
        // prova: comprimento em terceiro · mata: o mais curto vence; id antes do comprimento; desempate por tipo ou campo
        vence(contem(9, "loja abc"), contem(1, "loja"),
                regra(2, MatchField.MERCHANT, MatchType.EQUALS, "loja ab", 100, Source.USER));
    }

    @Test
    void deve_desempatar_pelo_menor_id() {
        // prova: empate total é estável · mata: a primeira da lista; o maior id
        vence(contem(1, "loja"), contem(2, "abcd"), contem(3, "bcde"));
    }

    @Test
    void deve_nao_categorizar_sem_regra_que_case() {
        // prova: vazio, nunca uma categoria padrão · mata: a primeira regra sem conferir o padrão
        ha();
        assertThat(categorizar("loja", "compra")).isEmpty();
        ha(contem(1, "outra coisa"));
        assertThat(categorizar("loja", "compra")).isEmpty();
    }

    @Test
    void deve_desempatar_o_id_como_o_banco_ordena() {
        // prova: menor id na ordem dos bytes · mata: compareTo do UUID, que compara com sinal
        CategoryRule menor = new CategoryRule(UUID.fromString("7fffffff-ffff-7fff-bfff-ffffffffffff"),
                MatchField.DESCRIPTION, MatchType.CONTAINS, "loja", new UUID(1, 1), 100, Source.USER, 0);
        CategoryRule maior = new CategoryRule(UUID.fromString("80000000-0000-7000-8000-000000000000"),
                MatchField.DESCRIPTION, MatchType.CONTAINS, "abcd", new UUID(1, 2), 100, Source.USER, 0);

        vence(menor, maior);
    }

    // ---- M-0052: a direção e a categoria que sumiu --------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"INCOME, EXPENSE", "EXPENSE, INCOME", "TRANSFER, EXPENSE", "TRANSFER, INCOME"})
    void deve_passar_a_regra_seguinte_quando_a_categoria_da_vencedora_e_de_outro_tipo(Category.Kind daVencedora,
            Category.Kind pedido) {
        // prova: G3 da M-0051, a direção · mata: tipo não conferido; desistir na primeira regra que casa; TRANSFER
        // aceita
        ha(regra(1, MatchField.DESCRIPTION, MatchType.CONTAINS, "loja", 1, Source.USER),
                regra(2, MatchField.DESCRIPTION, MatchType.CONTAINS, "loja", 2, Source.LEARNED));
        tipos.put(new UUID(1, 1), daVencedora);
        tipos.put(new UUID(1, 2), pedido);

        assertThat(motor.categorize(new Categorizer.Text(ANA, null, "loja"), pedido))
                .contains(new Categorizer.Match(new UUID(1, 2), new UUID(0, 2), Source.LEARNED));
    }

    @Test
    void deve_nao_categorizar_quando_nenhuma_regra_que_casa_serve_ao_tipo() {
        // prova: vazio, e não a melhor de outro tipo · mata: cair na primeira quando nenhuma serve
        ha(contem(1, "loja"), contem(2, "loj"));
        tipos.put(new UUID(1, 1), Category.Kind.INCOME);
        tipos.put(new UUID(1, 2), Category.Kind.TRANSFER);

        assertThat(categorizar(null, "loja")).isEmpty();
    }

    @Test
    void deve_passar_a_regra_seguinte_quando_a_categoria_da_vencedora_acabou_de_ser_excluida() {
        // prova: a categoria é relida com trava, depois das regras · mata: devolver a categoria da regra sem segurá-la;
        // desistir na excluída
        ha(regra(1, MatchField.DESCRIPTION, MatchType.CONTAINS, "loja", 1, Source.USER), contem(2, "loj"));
        excluidas.add(new UUID(1, 1));

        assertThat(categorizar(null, "loja")).map(Categorizer.Match::ruleId).contains(new UUID(0, 2));
    }

    @Test
    void deve_segurar_a_categoria_com_a_trava_compartilhada_e_so_a_das_regras_que_casam() {
        // prova: trava compartilhada, que não enfileira lançamentos nem impede a correção que vem junto · mata: «lock»
        // (for update na categoria da pessoa); ler sem trava; travar a categoria de toda regra
        ha(contem(1, "loja"), contem(2, "mercado"));

        assertThat(categorizar(null, "loja")).isPresent();

        verify(categorias).share(ANA, new UUID(1, 1));
        verify(categorias, never()).share(ANA, new UUID(1, 2));
        verify(categorias, never()).lock(any(), any());
        verify(categorias, never()).find(any(), any());
    }
}
