package com.fintrack.users.application.port.in;

import java.util.List;
import java.util.UUID;

/** Quem provou a senha: o identificador, os papéis e a versão da linha conferida, sem dado pessoal. */
public record VerifiedUser(UUID id, List<String> roles, long version) {

    public VerifiedUser {
        roles = List.copyOf(roles);
    }
}
