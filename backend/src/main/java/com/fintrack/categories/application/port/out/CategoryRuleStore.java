package com.fintrack.categories.application.port.out;

import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.shared.paging.PedidoDePagina;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Só as regras vivas de {@code user}, na leitura e na escrita. */
public interface CategoryRuleStore {

    Optional<CategoryRule> find(UUID user, UUID id);

    /** Todas, sem ordem prometida. */
    List<CategoryRule> all(UUID user);

    /** @throws com.fintrack.shared.problem.ConflitoException se já há regra com o mesmo campo, tipo e padrão */
    void insert(UUID user, CategoryRule rule, Instant when);

    /**
     * Grava se a versão ainda é a de {@code rule} e devolve a gravada; vazio se ficou para trás ou a regra sumiu.
     *
     * @throws com.fintrack.shared.problem.ConflitoException se outra regra já tem o mesmo campo, tipo e padrão
     */
    Optional<CategoryRule> update(UUID user, CategoryRule rule, Instant when);

    /** @throws com.fintrack.shared.problem.RecursoNaoEncontradoException se a regra já não está viva */
    void delete(UUID user, UUID id, Instant when);

    List<CategoryRule> page(UUID user, PedidoDePagina page);

    long count(UUID user);
}
