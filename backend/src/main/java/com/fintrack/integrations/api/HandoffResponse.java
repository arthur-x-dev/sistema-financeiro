package com.fintrack.integrations.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.integrations.domain.port.Handoff;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;

@Schema(name = "HandoffResponse")
record HandoffResponse(
        @Schema(description = "openapi.conexoes.handoff.type", requiredMode = Schema.RequiredMode.REQUIRED)
        Handoff.Type type,
        @Schema(description = "openapi.conexoes.handoff.url") @JsonInclude(JsonInclude.Include.NON_NULL)
        URI url,
        @Schema(description = "openapi.conexoes.handoff.token") @JsonInclude(JsonInclude.Include.NON_NULL)
        String token,
        @Schema(description = "openapi.conexoes.handoff.expiresAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant expiresAt) {

    static HandoffResponse de(Handoff h) {
        return new HandoffResponse(h.type(), h.url(), h.token(), h.expiresAt());
    }

    /** Sem o token e sem o endereço, que leva o token da sessão. */
    @Override
    public String toString() {
        return "HandoffResponse[type=" + type + ", expiresAt=" + expiresAt + "]";
    }
}
