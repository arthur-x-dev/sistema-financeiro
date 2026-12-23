package com.fintrack.users.application.port.in;

import java.util.List;
import java.util.UUID;

/** Quem provou a senha: o identificador e os papéis, sem dado pessoal. */
public record VerifiedUser(UUID id, List<String> roles) {

    public VerifiedUser {
        roles = List.copyOf(roles);
    }
}
