package com.fintrack.users.domain.event;

import java.util.UUID;

/**
 * Uma conta vai ser apagada de vez. É síncrono, na mesma transação: cada módulo apaga o que guarda dela antes de
 * {@code users}, e a falha de um desfaz tudo. O e-mail vem nulo quando outra conta não excluída já o usa.
 */
public record AccountPurging(UUID userId, String email) {

    /** Sem o e-mail. */
    @Override
    public String toString() {
        return "AccountPurging[userId=" + userId + "]";
    }
}
