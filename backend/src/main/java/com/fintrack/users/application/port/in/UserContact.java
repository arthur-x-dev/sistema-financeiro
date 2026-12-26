package com.fintrack.users.application.port.in;

import java.util.UUID;

/** Para onde escrever a um usuário ativo: o e-mail é o do cadastro e fica fora do {@code toString()}. */
public record UserContact(UUID id, String email) {

    @Override
    public String toString() {
        return "UserContact[id=" + id + "]";
    }
}
