package com.fintrack.transactions.application.port.in;

import java.util.UUID;

/** Exclui logicamente; o que já foi lançado fica. A que a pessoa não vê, ou já excluiu, não é encontrada. */
public interface DeleteRecurrence {

    void delete(UUID userId, UUID id, String ip);
}
