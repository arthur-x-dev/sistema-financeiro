package com.fintrack.transactions.application.attachments;

import java.io.InputStream;
import java.util.Optional;
import java.util.UUID;

/**
 * Os bytes dos comprovantes, endereçados só por ids gerados pela aplicação. Falha do armazenamento é
 * {@code ServicoIndisponivelException}.
 */
public interface AttachmentStorage {

    /** Grava o arquivo inteiro ou nada. */
    void save(UUID userId, UUID id, InputStream content);

    /** Vazio se o arquivo não existe. */
    Optional<byte[]> read(UUID userId, UUID id);

    /** Apagar o que não existe não falha. */
    void delete(UUID userId, UUID id);

    void deleteAll(UUID userId);
}
