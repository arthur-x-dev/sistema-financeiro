package com.fintrack.accounts.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(name = "InstitutionResponse")
record InstitutionResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.instituicoes.name", requiredMode = Schema.RequiredMode.REQUIRED)
        String name) {
}
