package com.fintrack.users.application.port.in;

import java.util.List;
import java.util.UUID;

/** O usuário cadastrado: nada de senha, hash nem token. */
public record RegisteredUser(UUID id, String email, String displayName, List<String> roles) {

    public RegisteredUser {
        roles = List.copyOf(roles);
    }
}
