package com.fintrack.users.application.port.out;

import java.util.List;
import java.util.UUID;

/** O que o armazenamento devolve para conferir a senha; o hash e o carimbo dele ficam fora do {@code toString()}. */
public record CredencialArmazenada(UUID id, String passwordHash, String status, List<String> roles, String carimbo) {

    public CredencialArmazenada {
        roles = List.copyOf(roles);
    }

    @Override
    public String toString() {
        return "CredencialArmazenada[id=" + id + "]";
    }
}
