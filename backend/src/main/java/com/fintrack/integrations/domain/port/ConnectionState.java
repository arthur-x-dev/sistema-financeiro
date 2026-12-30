package com.fintrack.integrations.domain.port;

import com.fintrack.integrations.domain.ConnectionStatus;
import java.time.Instant;

/** O que o provedor diz da conexão. O prazo do consentimento pode faltar. */
public record ConnectionState(ConnectionStatus status, Instant consentExpiresAt) {
}
