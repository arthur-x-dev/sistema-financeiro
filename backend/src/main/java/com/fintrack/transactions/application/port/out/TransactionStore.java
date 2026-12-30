package com.fintrack.transactions.application.port.out;

import com.fintrack.transactions.application.port.in.Transaction;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** As transações gravadas. Tudo é filtrado pelo dono e, menos o expurgo, ignora as excluídas. */
public interface TransactionStore {

    void insert(UUID userId, Transaction transaction);

    Optional<Transaction> find(UUID userId, UUID id);

    /** Grava a transação mudada se a versão ainda é a esperada, e sobe a versão. Vazio se nada foi gravado. */
    Optional<Transaction> update(UUID userId, Transaction changed, long expectedVersion, Instant now);

    /** A linha que acabou de ser excluída, como está no banco; vazio se não havia transação viva. */
    Optional<Transaction> softDelete(UUID userId, UUID id, Instant now);

    boolean existsInAccount(UUID userId, UUID accountId);

    /** Solta a categoria das transações da pessoa que a apontam, subindo a versão. */
    void uncategorize(UUID userId, UUID categoryId, Instant now);

    /** Apaga de vez as transações da pessoa, também as excluídas. */
    void purge(UUID userId);
}
