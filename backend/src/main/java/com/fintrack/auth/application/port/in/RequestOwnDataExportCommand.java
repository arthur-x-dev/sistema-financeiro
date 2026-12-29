package com.fintrack.auth.application.port.in;

import java.util.UUID;

/** O pedido de exportação de quem está autenticado. */
public record RequestOwnDataExportCommand(UUID usuario, String currentPassword, String ip) {

    /** Sem a senha nem o IP. */
    @Override
    public String toString() {
        return "RequestOwnDataExportCommand[usuario=" + usuario + "]";
    }
}
