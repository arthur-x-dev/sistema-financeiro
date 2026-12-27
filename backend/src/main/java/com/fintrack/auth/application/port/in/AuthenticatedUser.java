package com.fintrack.auth.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Quem fez o pedido: o identificador e os papéis de agora, sem dado pessoal, e o access token que usou ({@code jti} e
 * validade), que é o que o logout revoga.
 */
public record AuthenticatedUser(UUID id, List<String> roles, UUID jti, Instant expiraEm) {

    public AuthenticatedUser {
        roles = List.copyOf(roles);
    }
}
