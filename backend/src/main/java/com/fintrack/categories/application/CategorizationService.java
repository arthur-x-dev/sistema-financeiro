package com.fintrack.categories.application;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.categories.domain.TextNormalizer;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/**
 * O motor das regras. O texto da pessoa e o padrão são só comparados como texto: nada vira expressão regular nem
 * {@code like}.
 */
public final class CategorizationService implements Categorizer {

    /**
     * Da pessoa antes da aprendida, menor prioridade, padrão mais longo, menor id. O id vai como texto porque o
     * {@code compareTo} do {@code UUID} compara com sinal e discorda da ordem do banco.
     */
    private static final Comparator<CategoryRule> VITORIA = Comparator
            .comparing(CategoryRule::source)
            .thenComparingInt(CategoryRule::priority)
            .thenComparingInt(regra -> -regra.pattern().codePointCount(0, regra.pattern().length()))
            .thenComparing(regra -> regra.id().toString());

    private final CategoryRuleStore regras;

    private final CategoryStore categorias;

    public CategorizationService(CategoryRuleStore regras, CategoryStore categorias) {
        this.regras = Objects.requireNonNull(regras);
        this.categorias = Objects.requireNonNull(categorias);
    }

    @Override
    public Optional<Categorizer.Match> categorize(Categorizer.Text text, Category.Kind kind) {
        String estabelecimento = normalizar(text.merchant());
        String descricao = normalizar(text.description());
        return regras.all(text.userId()).stream()
                .filter(regra -> casa(regra, switch (regra.matchField()) {
                    case MERCHANT -> estabelecimento;
                    case DESCRIPTION -> descricao;
                }))
                .sorted(VITORIA)
                .filter(regra -> serve(text, regra, kind))
                .findFirst()
                .map(regra -> new Categorizer.Match(regra.categoryId(), regra.id(), regra.source()));
    }

    /**
     * Relê a categoria com trava compartilhada: a excluída depois da leitura das regras fica de fora. A trava é a de
     * quem só usa, e não enfileira os lançamentos.
     */
    private boolean serve(Categorizer.Text text, CategoryRule regra, Category.Kind kind) {
        return categorias.share(text.userId(), regra.categoryId())
                .filter(categoria -> categoria.kind() == kind)
                .isPresent();
    }

    private static String normalizar(String texto) {
        return texto == null ? null : TextNormalizer.normalize(texto);
    }

    private static boolean casa(CategoryRule regra, String texto) {
        return texto != null && switch (regra.matchType()) {
            case EQUALS -> texto.equals(regra.pattern());
            case CONTAINS -> texto.contains(regra.pattern());
            case STARTS_WITH -> texto.startsWith(regra.pattern());
        };
    }
}
