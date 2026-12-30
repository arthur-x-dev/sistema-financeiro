package com.fintrack.categories.application.port.out;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.shared.paging.PedidoDePagina;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Só o que está vivo e é visível a {@code user}: as categorias dele e as do sistema. Escrita, só nas dele. */
public interface CategoryStore {

    Optional<Category> find(UUID user, UUID id);

    /** Como {@link #find}, segurando a linha até o fim da transação: quem cria filha e quem exclui esperam um pelo outro. */
    Optional<Category> lock(UUID user, UUID id);

    /** Como {@link #find}, com trava compartilhada: quem exclui ou renomeia espera o fim da transação. */
    Optional<Category> share(UUID user, UUID id);

    /** @throws com.fintrack.shared.problem.ConflitoException se um irmão já tem o nome */
    void insert(UUID user, Category category, Instant when);

    /**
     * Vazio se a versão ficou para trás, a categoria deixou de existir ou o nome é o de um irmão do sistema.
     *
     * @throws com.fintrack.shared.problem.ConflitoException se um irmão da própria pessoa já tem o nome
     */
    Optional<Category> rename(UUID user, UUID id, long version, String name, Instant when);

    void delete(UUID user, UUID id, Instant when);

    boolean hasChildren(UUID user, UUID id);

    List<Category> page(UUID user, Category.Kind kind, PedidoDePagina page);

    long count(UUID user, Category.Kind kind);
}
