package com.fintrack.accounts.application.port.in;

import java.util.UUID;

/** Exclusão lógica. Conta que não se vê, ou já excluída, é recurso não encontrado. */
public interface DeleteAccount {

    void delete(UUID userId, UUID id, String ip);
}
