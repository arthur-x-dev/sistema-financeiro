package com.fintrack.users.application.port.in;

import java.util.UUID;

/**
 * Pedido de exportação dos próprios dados, já com a senha conferida por quem chama. O carimbo identifica a senha que foi
 * conferida (o de {@link VerifiedUser}); o IP vai só para a trilha.
 */
public record RequestDataExportCommand(UUID usuario, String carimbo, String ip) {

    /** Sem o carimbo, que vem do hash da senha, nem o IP, que é dado pessoal. */
    @Override
    public String toString() {
        return "RequestDataExportCommand[usuario=" + usuario + "]";
    }
}
