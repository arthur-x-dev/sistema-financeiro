package com.fintrack.integrations.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(name = "CreateBankConnectionRequest")
record CreateBankConnectionRequest(
        @Schema(description = "openapi.conexoes.institutionId", types = {"string", "null"}, format = "uuid")
        UUID institutionId) {
}
