package com.fintrack.auth.application.port.in;

import java.util.UUID;

/** O pedido de exclusão de quem está autenticado. */
public record DeleteOwnAccountCommand(UUID usuario, String currentPassword, String ip) {

    /** Sem a senha nem o IP. */
    @Override
    public String toString() {
        return "DeleteOwnAccountCommand[usuario=" + usuario + "]";
    }
}
