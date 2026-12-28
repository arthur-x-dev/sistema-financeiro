package com.fintrack.users.application.port.in;

import java.time.Instant;
import java.util.UUID;

/** Um pedido de exportação; {@code data} é o JSON, só em {@code READY}. */
public record DataExport(UUID id, DataExportStatus status, Instant requestedAt, Instant completedAt,
                         Instant expiresAt, String data) {

    /** Sem os dados: são tudo o que se sabe da pessoa. */
    @Override
    public String toString() {
        return "DataExport[id=" + id + ", status=" + status + ", requestedAt=" + requestedAt + ", completedAt="
                + completedAt + ", expiresAt=" + expiresAt + "]";
    }
}
