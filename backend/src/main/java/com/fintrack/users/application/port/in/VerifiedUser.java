package com.fintrack.users.application.port.in;

import java.util.List;
import java.util.UUID;

/**
 * Quem provou a senha: o identificador, os papéis e um carimbo da senha conferida, sem dado pessoal. O carimbo muda quando a
 * senha muda, e só então; é derivado do hash e fica fora do {@code toString()}.
 */
public record VerifiedUser(UUID id, List<String> roles, String carimbo) {

    public VerifiedUser {
        roles = List.copyOf(roles);
    }

    @Override
    public String toString() {
        return "VerifiedUser[id=" + id + "]";
    }
}
