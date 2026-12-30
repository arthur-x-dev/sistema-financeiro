package com.fintrack.transactions.application.port.out;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.Recurrence;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * As recorrências gravadas. Tudo é filtrado pelo dono, menos {@link #findDue}, que é do job e atravessa as pessoas; e
 * tudo, menos o expurgo, ignora as excluídas.
 */
public interface RecurrenceStore {

    /** Uma recorrência na lista do job. */
    record Due(UUID id, UUID userId) {
    }

    void insert(UUID userId, Recurrence recurrence);

    Optional<Recurrence> find(UUID userId, UUID id);

    /** Ordena por {@code nextDate}, {@code createdAt} ou {@code description}, com o id no empate. */
    Pagina<Recurrence> list(UUID userId, PedidoDePagina page);

    /** Grava a recorrência mudada se a versão ainda é a esperada, e sobe a versão. Vazio se nada foi gravado. */
    Optional<Recurrence> update(UUID userId, Recurrence changed, long expectedVersion, Instant now);

    /** Falso se não havia recorrência viva. */
    boolean softDelete(UUID userId, UUID id, Instant now);

    /**
     * Até {@code limit} vivas de todas as pessoas, com a próxima data até {@code until} e não passada do fim, na ordem do
     * id e depois de {@code afterId}; {@code afterId} nulo é o começo.
     */
    List<Due> findDue(LocalDate until, UUID afterId, int limit);

    /** Grava a próxima data se a versão ainda é a esperada, e sobe a versão. Falso se nada foi gravado. */
    boolean advance(UUID userId, UUID id, long expectedVersion, LocalDate next, Instant now);

    boolean existsInAccount(UUID userId, UUID accountId);

    /** Solta a categoria das recorrências da pessoa que a apontam, subindo a versão. */
    void uncategorize(UUID userId, UUID categoryId, Instant now);

    /** Apaga de vez as recorrências da pessoa, também as excluídas; as transações delas já têm de ter saído. */
    void purge(UUID userId);
}
