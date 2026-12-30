package com.fintrack.categories.application;

import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.categories.application.port.in.ListCategoryRules;
import com.fintrack.categories.application.port.in.UpdateCategoryRule;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.categories.domain.TextNormalizer;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/** As regras de categoria da pessoa. A trilha guarda ação, id e nomes de campo, nunca o padrão. */
public final class CategoryRuleService
        implements ListCategoryRules, CreateCategoryRule, UpdateCategoryRule, DeleteCategoryRule, LearnCategory {

    private static final String ENTIDADE = "category_rule";
    private static final int MINIMO_DO_PADRAO = 3;
    private static final int PRIORIDADE_DA_APRENDIDA = 100;

    private final CategoryRuleStore regras;
    private final CategoryStore categorias;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public CategoryRuleService(CategoryRuleStore regras, CategoryStore categorias, TrilhaDeAuditoria trilha,
            Clock clock, TransactionOperations transacao) {
        this.regras = Objects.requireNonNull(regras);
        this.categorias = Objects.requireNonNull(categorias);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public Pagina<CategoryRule> list(ListCategoryRules.Query query) {
        return Pagina.de(regras.page(query.userId(), query.page()), query.page(), regras.count(query.userId()));
    }

    @Override
    public CategoryRule create(CreateCategoryRule.Command comando) {
        String padrao = padrao(comando.pattern());
        return transacao.execute(status -> criar(comando, padrao));
    }

    private CategoryRule criar(CreateCategoryRule.Command comando, String padrao) {
        travarCategoria(comando.userId(), comando.categoryId());
        Instant agora = clock.instant();
        CategoryRule nova = new CategoryRule(UuidCreator.getTimeOrderedEpoch(agora), comando.matchField(),
                comando.matchType(), padrao, comando.categoryId(), comando.priority(), CategoryRule.Source.USER, 0);
        regras.insert(comando.userId(), nova, agora);
        registrar(comando.userId(), "CATEGORY_RULE_CREATED", nova.id(), comando.ip(), null);
        return nova;
    }

    @Override
    public CategoryRule update(UpdateCategoryRule.Command comando) {
        return transacao.execute(status -> editar(comando));
    }

    private CategoryRule editar(UpdateCategoryRule.Command comando) {
        CategoryRule atual = exigir(comando.userId(), comando.id());
        String padrao = comando.pattern() == null ? atual.pattern() : padrao(comando.pattern());
        if (comando.categoryId() != null) {
            travarCategoria(comando.userId(), comando.categoryId());
        }
        CategoryRule pedida = new CategoryRule(atual.id(),
                Objects.requireNonNullElse(comando.matchField(), atual.matchField()),
                Objects.requireNonNullElse(comando.matchType(), atual.matchType()),
                padrao,
                Objects.requireNonNullElse(comando.categoryId(), atual.categoryId()),
                Objects.requireNonNullElse(comando.priority(), atual.priority()),
                CategoryRule.Source.USER,
                comando.version());
        CategoryRule gravada = regras.update(comando.userId(), pedida, clock.instant())
                .orElseThrow(ConflitoException::new);
        registrar(comando.userId(), "CATEGORY_RULE_UPDATED", comando.id(), comando.ip(),
                Map.of("fields", enviados(comando)));
        return gravada;
    }

    private static List<String> enviados(UpdateCategoryRule.Command comando) {
        List<String> campos = new ArrayList<>();
        anotar(campos, "matchField", comando.matchField());
        anotar(campos, "matchType", comando.matchType());
        anotar(campos, "pattern", comando.pattern());
        anotar(campos, "categoryId", comando.categoryId());
        anotar(campos, "priority", comando.priority());
        return List.copyOf(campos);
    }

    private static void anotar(List<String> campos, String campo, Object valor) {
        if (valor != null) {
            campos.add(campo);
        }
    }

    @Override
    public void delete(DeleteCategoryRule.Command comando) {
        transacao.executeWithoutResult(status -> excluir(comando));
    }

    private void excluir(DeleteCategoryRule.Command comando) {
        exigir(comando.userId(), comando.id());
        regras.delete(comando.userId(), comando.id(), clock.instant());
        registrar(comando.userId(), "CATEGORY_RULE_DELETED", comando.id(), comando.ip(), null);
    }

    /** Sem {@code lock} na categoria: quem chama já a segura com a trava compartilhada. */
    @Override
    public void learn(LearnCategory.Command comando) {
        boolean peloEstabelecimento = comando.merchant() != null;
        String padrao = TextNormalizer.normalize(
                peloEstabelecimento ? comando.merchant() : comando.description());
        if (curtoDemais(padrao)) {
            return;
        }
        Instant agora = clock.instant();
        CategoryRule proposta = new CategoryRule(UuidCreator.getTimeOrderedEpoch(agora),
                peloEstabelecimento ? CategoryRule.MatchField.MERCHANT : CategoryRule.MatchField.DESCRIPTION,
                CategoryRule.MatchType.EQUALS, padrao, comando.categoryId(), PRIORIDADE_DA_APRENDIDA,
                CategoryRule.Source.LEARNED, 0);
        Optional<CategoryRule> gravada = regras.learn(comando.userId(), proposta, agora);
        gravada.ifPresent(regra -> registrarAprendizado(comando, regra));
    }

    /** A versão zero é a da regra que acabou de nascer: a troca de categoria sempre a sobe. */
    private void registrarAprendizado(LearnCategory.Command comando, CategoryRule regra) {
        if (regra.version() == 0) {
            registrar(comando.userId(), "CATEGORY_RULE_CREATED", regra.id(), comando.ip(), null);
        } else {
            registrar(comando.userId(), "CATEGORY_RULE_UPDATED", regra.id(), comando.ip(),
                    Map.of("fields", List.of("categoryId")));
        }
    }

    /** A de outra pessoa e a excluída são como a que não existe. */
    private CategoryRule exigir(UUID user, UUID id) {
        return regras.find(user, id).orElseThrow(RecursoNaoEncontradoException::new);
    }

    /** A trava dura até o commit: a exclusão da categoria espera a regra e a leva junto. */
    private void travarCategoria(UUID user, UUID categoria) {
        categorias.lock(user, categoria)
                .orElseThrow(() -> new CampoInvalidoException("categoryId", "validation.regra-categoria"));
    }

    /** O mínimo vale sobre o que se compara: um padrão vazio casaria com tudo. */
    private static String padrao(String texto) {
        String normalizado = TextNormalizer.normalize(texto);
        if (curtoDemais(normalizado)) {
            throw new CampoInvalidoException("pattern", "validation.regra-padrao");
        }
        return normalizado;
    }

    private static boolean curtoDemais(String normalizado) {
        return normalizado.codePointCount(0, normalizado.length()) < MINIMO_DO_PADRAO;
    }

    private void registrar(UUID ator, String acao, UUID id, String ip, Map<String, Object> detalhes) {
        trilha.registrar(new EventoDeAuditoria(ator, acao, ENTIDADE, id, ip, detalhes));
    }
}
