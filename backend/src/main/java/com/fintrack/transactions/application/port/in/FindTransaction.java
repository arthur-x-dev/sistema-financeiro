package com.fintrack.transactions.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Vazio se a transação não existe, foi excluída ou é de outra pessoa. */
public interface FindTransaction {

    Optional<Transaction> find(UUID userId, UUID id);
}
