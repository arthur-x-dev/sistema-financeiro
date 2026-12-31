package com.fintrack.integrations.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "ProviderResponse")
record ProviderResponse(
        @Schema(description = "openapi.conexoes.provider", requiredMode = Schema.RequiredMode.REQUIRED)
        String id,
        @Schema(description = "openapi.conexoes.simulated", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean simulated) {
}
