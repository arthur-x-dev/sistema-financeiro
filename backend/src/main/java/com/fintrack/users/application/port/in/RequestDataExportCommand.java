package com.fintrack.users.application.port.in;

import java.util.UUID;

/** Pedido de exportação dos próprios dados; o IP vai só para a trilha. */
public record RequestDataExportCommand(UUID usuario, String ip) {

    /** Sem o IP. */
    @Override
    public String toString() {
        return "RequestDataExportCommand[usuario=" + usuario + "]";
    }
}
