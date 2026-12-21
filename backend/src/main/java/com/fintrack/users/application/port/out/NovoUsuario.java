package com.fintrack.users.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** O que o armazenamento grava de um usuário novo; o hash fica fora do {@code toString()}. */
public record NovoUsuario(UUID id, String email, String passwordHash, String displayName, List<String> roles,
                          Instant criadoEm) {

    public NovoUsuario {
        roles = List.copyOf(roles);
    }

    @Override
    public String toString() {
        return "NovoUsuario[id=" + id + "]";
    }
}
