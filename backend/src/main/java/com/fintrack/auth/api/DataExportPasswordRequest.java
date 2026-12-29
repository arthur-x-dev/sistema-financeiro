package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** O corpo do pedido de exportação. */
@Schema(name = "DataExportPasswordRequest")
record DataExportPasswordRequest(
        @NotNull @Size(min = 1, max = 128)
        @Schema(description = "openapi.exportacao.currentPassword", minLength = 1, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String currentPassword) {

    @Override
    public String toString() {
        return "DataExportPasswordRequest[]";
    }
}
