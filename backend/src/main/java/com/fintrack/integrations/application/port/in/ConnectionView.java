package com.fintrack.integrations.application.port.in;

import com.fintrack.integrations.domain.ConnectionStatus;
import java.time.Instant;
import java.util.UUID;

/** A conexão como sai do módulo: sem a referência do provedor e sem a credencial. */
public record ConnectionView(UUID id, UUID institutionId, String provider, ConnectionStatus status,
        String statusReason, Instant consentExpiresAt, Instant lastSyncedAt, Instant createdAt) {
}
