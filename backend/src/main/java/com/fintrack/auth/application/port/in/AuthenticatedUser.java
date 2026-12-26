package com.fintrack.auth.application.port.in;

import java.util.List;
import java.util.UUID;

/** Quem fez o pedido: o identificador e os papéis de agora, sem dado pessoal. */
public record AuthenticatedUser(UUID id, List<String> roles) {

    public AuthenticatedUser {
        roles = List.copyOf(roles);
    }
}
