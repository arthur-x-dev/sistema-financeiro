package com.fintrack.transactions.application.port.out;

import com.fintrack.transactions.application.port.in.Transaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** As transações gravadas, com as tags de cada uma. Tudo é filtrado pelo dono e, menos o expurgo, ignora as excluídas. */
public interface TransactionStore {

    /** Grava a transação sem as tags, que entram só por {@link #replaceTags}. */
    void insert(UUID userId, Transaction transaction);

    Optional<Transaction> find(UUID userId, UUID id);

    /** Grava a transação mudada se a versão ainda é a esperada, e sobe a versão. Vazio se nada foi gravado. Não grava tag. */
    Optional<Transaction> update(UUID userId, Transaction changed, long expectedVersion, Instant now);

    /**
     * Troca as tags da transação, criando as que a pessoa ainda não tem, e devolve o que ficou gravado, na ordem da
     * resposta. Quem chama já segura a linha da transação, porque a gravou nesta transação de banco.
     */
    List<String> replaceTags(UUID userId, UUID transactionId, List<String> tags);

    /** A linha que acabou de ser excluída, como está no banco; vazio se não havia transação viva. */
    Optional<Transaction> softDelete(UUID userId, UUID id, Instant now);

    /** As pernas vivas da transferência, em qualquer ordem, lidas sem trava: o grupo de uma linha não muda. */
    List<Transaction> findTransfer(UUID userId, UUID transferGroupId);

    boolean existsInAccount(UUID userId, UUID accountId);

    /** Solta a categoria das transações da pessoa que a apontam, subindo a versão. */
    void uncategorize(UUID userId, UUID categoryId, Instant now);

    /** Apaga de vez as transações da pessoa, também as excluídas, e antes delas as tags. */
    void purge(UUID userId);
}
