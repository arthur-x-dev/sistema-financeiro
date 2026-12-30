package com.fintrack.categories.application;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.FindCategory;
import com.fintrack.categories.application.port.in.ListCategories;
import com.fintrack.categories.application.port.in.LockCategory;
import com.fintrack.categories.application.port.in.RenameCategory;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.categories.domain.event.CategoryDeleted;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/** As categorias da pessoa. A trilha guarda ação e id, nunca o nome. */
public final class CategoryService
        implements ListCategories, CreateCategory, RenameCategory, DeleteCategory, FindCategory, LockCategory {

    private static final String ENTIDADE = "category";

    private final CategoryStore categorias;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final ApplicationEventPublisher eventos;

    public CategoryService(CategoryStore categorias, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao, ApplicationEventPublisher eventos) {
        this.categorias = Objects.requireNonNull(categorias);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.eventos = Objects.requireNonNull(eventos);
    }

    @Override
    public Pagina<Category> list(ListCategories.Query query) {
        return Pagina.de(categorias.page(query.userId(), query.kind(), query.page()), query.page(),
                categorias.count(query.userId(), query.kind()));
    }

    @Override
    public Optional<Category> find(UUID user, UUID id) {
        return categorias.find(user, id);
    }

    @Override
    public Optional<Category> lock(UUID user, UUID id) {
        return categorias.share(user, id);
    }

    @Override
    public Category create(CreateCategory.Command comando) {
        if (comando.kind() == Category.Kind.TRANSFER) {
            throw new CampoInvalidoException("kind", "validation.categoria-tipo");
        }
        return transacao.execute(status -> criar(comando));
    }

    private Category criar(CreateCategory.Command comando) {
        if (comando.parentId() != null) {
            exigirPai(comando);
        }
        Instant agora = clock.instant();
        Category nova = new Category(UuidCreator.getTimeOrderedEpoch(agora), comando.name(), comando.kind(),
                comando.parentId(), false, 0);
        categorias.insert(comando.userId(), nova, agora);
        registrar(comando.userId(), "CATEGORY_CREATED", nova.id(), comando.ip(), null);
        return nova;
    }

    /** Um nível só, do mesmo tipo. A mesma recusa para o pai que não existe e para o de outra pessoa. */
    private void exigirPai(CreateCategory.Command comando) {
        categorias.lock(comando.userId(), comando.parentId())
                .filter(pai -> pai.parentId() == null && pai.kind() == comando.kind())
                .orElseThrow(() -> new CampoInvalidoException("parentId", "validation.categoria-pai"));
    }

    @Override
    public Category rename(RenameCategory.Command comando) {
        return transacao.execute(status -> renomear(comando));
    }

    private Category renomear(RenameCategory.Command comando) {
        exigirDaPessoa(categorias.find(comando.userId(), comando.id()));
        Category gravada = categorias.rename(comando.userId(), comando.id(), comando.version(), comando.name(),
                clock.instant()).orElseThrow(ConflitoException::new);
        registrar(comando.userId(), "CATEGORY_UPDATED", comando.id(), comando.ip(),
                Map.of("fields", List.of("name")));
        return gravada;
    }

    @Override
    public void delete(DeleteCategory.Command comando) {
        transacao.executeWithoutResult(status -> excluir(comando));
    }

    private void excluir(DeleteCategory.Command comando) {
        // a trava vem antes de procurar filhas: a que está nascendo ainda não aparece
        exigirDaPessoa(categorias.lock(comando.userId(), comando.id()));
        if (categorias.hasChildren(comando.userId(), comando.id())) {
            throw new ConflitoException();
        }
        categorias.delete(comando.userId(), comando.id(), clock.instant());
        eventos.publishEvent(new CategoryDeleted(comando.userId(), comando.id()));
        registrar(comando.userId(), "CATEGORY_DELETED", comando.id(), comando.ip(), null);
    }

    /** A de outra pessoa não chega aqui (404); a do sistema é visível, e por isso o conflito. */
    private static void exigirDaPessoa(Optional<Category> categoria) {
        if (categoria.orElseThrow(RecursoNaoEncontradoException::new).system()) {
            throw new ConflitoException();
        }
    }

    private void registrar(UUID ator, String acao, UUID id, String ip, Map<String, Object> detalhes) {
        trilha.registrar(new EventoDeAuditoria(ator, acao, ENTIDADE, id, ip, detalhes));
    }
}
