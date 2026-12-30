package com.fintrack.integrations.domain;

import java.util.Set;

/**
 * Estados da conexão bancária (ADR-0001, seção 5, com as quatro transições da nota de 2026-12-30). {@code REVOKED} é
 * final.
 */
public enum ConnectionStatus {
    PENDING,
    ACTIVE,
    EXPIRED,
    REVOKED,
    ERROR;

    /**
     * Diz se passar a {@code destino} é uma transição. Repetir o estado atual não é: devolve {@code false}.
     *
     * @throws IllegalStateException quando o diagrama não tem a transição
     */
    public boolean changesTo(ConnectionStatus destino) {
        if (destino == this) {
            return false;
        }
        Set<ConnectionStatus> permitidos = switch (this) {
            case PENDING -> Set.of(ACTIVE, ERROR, REVOKED);
            case ACTIVE -> Set.of(EXPIRED, REVOKED, ERROR);
            case EXPIRED -> Set.of(ACTIVE, REVOKED);
            case ERROR -> Set.of(ACTIVE, EXPIRED, REVOKED);
            case REVOKED -> Set.of();
        };
        if (!permitidos.contains(destino)) {
            throw new IllegalStateException("transicao de conexao fora do diagrama: " + this + " -> " + destino);
        }
        return true;
    }
}
