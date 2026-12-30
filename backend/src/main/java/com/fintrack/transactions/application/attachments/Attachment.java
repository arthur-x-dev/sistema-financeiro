package com.fintrack.transactions.application.attachments;

import java.time.Instant;
import java.util.UUID;

/** Um comprovante guardado. O nome é dado da pessoa: fora do {@link #toString()}. */
public record Attachment(UUID id, UUID transactionId, String fileName, String contentType, long sizeBytes,
        Instant createdAt) {

    @Override
    public String toString() {
        return "Attachment[id=" + id + ", transactionId=" + transactionId + "]";
    }
}
