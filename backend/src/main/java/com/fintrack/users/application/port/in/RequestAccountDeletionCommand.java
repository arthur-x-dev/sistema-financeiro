package com.fintrack.users.application.port.in;

import java.util.UUID;

/**
 * O pedido de exclusão da própria conta, já com a senha conferida por quem chama. O carimbo identifica a senha que foi
 * conferida, para {@code users} recusar o pedido se ela mudar antes de a conta ser marcada.
 */
public record RequestAccountDeletionCommand(UUID usuario, String carimbo, String ip) {

    /** Sem o carimbo, que vem do hash da senha, nem o IP, que é dado pessoal. */
    @Override
    public String toString() {
        return "RequestAccountDeletionCommand[usuario=" + usuario + "]";
    }
}
