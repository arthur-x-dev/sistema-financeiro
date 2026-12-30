package com.fintrack.integrations.domain.port;

import java.time.Instant;

/** Aviso do provedor com a origem conferida. Nada do corpo além disto entra. */
public record VerifiedWebhook(String eventId, Type type, String providerRef, Instant occurredAt) {

    public enum Type {
        TRANSACTIONS_AVAILABLE,
        CONNECTION_CHANGED
    }
}
