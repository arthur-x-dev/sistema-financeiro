package com.fintrack.integrations.domain.port;

import java.time.Instant;

/**
 * Aviso do provedor com a origem conferida. Nada do corpo além disto entra.
 *
 * @param signedAt o instante que a assinatura cobre
 */
public record VerifiedWebhook(String eventId, Type type, String providerRef, Instant occurredAt, Instant signedAt) {

    public enum Type {
        TRANSACTIONS_AVAILABLE,
        CONNECTION_CHANGED
    }

    /** Sem os ids do provedor, que não vão a log. */
    @Override
    public String toString() {
        return "VerifiedWebhook[type=" + type + "]";
    }
}
