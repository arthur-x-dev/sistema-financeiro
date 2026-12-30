package com.fintrack.integrations.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.domain.ConnectionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "BankConnectionResponse")
record BankConnectionResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.conexoes.institutionId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID institutionId,
        @Schema(description = "openapi.conexoes.provider", requiredMode = Schema.RequiredMode.REQUIRED)
        String provider,
        @Schema(description = "openapi.conexoes.simulated", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean simulated,
        @Schema(description = "openapi.conexoes.status", requiredMode = Schema.RequiredMode.REQUIRED)
        ConnectionStatus status,
        @Schema(description = "openapi.conexoes.statusReason") @JsonInclude(JsonInclude.Include.NON_NULL)
        String statusReason,
        @Schema(description = "openapi.conexoes.consentExpiresAt") @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant consentExpiresAt,
        @Schema(description = "openapi.conexoes.lastSyncedAt") @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant lastSyncedAt,
        @Schema(description = "openapi.conexoes.createdAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt) {

    static BankConnectionResponse de(ConnectionView c) {
        return new BankConnectionResponse(c.id(), c.institutionId(), c.provider(), Provedores.simulado(c.provider()),
                c.status(), c.statusReason(), c.consentExpiresAt(), c.lastSyncedAt(), c.createdAt());
    }
}
