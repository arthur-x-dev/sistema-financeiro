package com.fintrack.users.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Porta que lê o perfil de um usuário. */
public interface FindProfile {

    /** Vazio para usuário inexistente, apagado ou com status diferente de {@code ACTIVE}. */
    Optional<UserProfile> find(UUID id);
}
