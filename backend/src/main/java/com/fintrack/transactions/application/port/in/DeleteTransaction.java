package com.fintrack.transactions.application.port.in;

import java.util.UUID;

/** Exclui logicamente e desfaz o efeito no saldo. A que a pessoa não vê, ou já excluiu, não é encontrada. */
public interface DeleteTransaction {

    void delete(UUID userId, UUID id, String ip);
}
