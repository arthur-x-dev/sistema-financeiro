package com.fintrack.transactions.application.attachments;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** As linhas dos comprovantes. Tudo recortado pelo dono; transação ou anexo excluído não aparece. */
public interface AttachmentStore {

    /** Trava a linha da transação até o fim da transação do banco; {@code false} se ela não é da pessoa. */
    boolean lockTransaction(UUID userId, UUID transactionId);

    boolean transactionExists(UUID userId, UUID transactionId);

    int count(UUID userId, UUID transactionId);

    void insert(UUID userId, Attachment attachment, byte[] sha256);

    /** Pela criação. */
    List<Attachment> list(UUID userId, UUID transactionId);

    Optional<Attachment> find(UUID userId, UUID transactionId, UUID id);

    /** {@code false} se não há o que excluir. */
    boolean softDelete(UUID userId, UUID transactionId, UUID id, Instant when);

    /** Apaga de vez todas as linhas da pessoa, as excluídas inclusive. */
    void purge(UUID userId);

    /** Dos informados, os que têm o expurgo registrado na trilha e já não têm usuário. */
    Set<UUID> purged(Collection<UUID> userIds);
}
