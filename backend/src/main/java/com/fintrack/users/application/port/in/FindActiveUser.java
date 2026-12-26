package com.fintrack.users.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Porta pública que relê um usuário já autenticado: a sessão que se renova usa o status e os papéis de agora. */
public interface FindActiveUser {

    /** Vazio para usuário inexistente, apagado ou com status diferente de {@code ACTIVE}. */
    Optional<VerifiedUser> findActive(UUID id);
}
