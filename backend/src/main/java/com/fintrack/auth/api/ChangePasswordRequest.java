package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** O corpo da troca de senha. A política da senha nova é a do cadastro. */
@Schema(name = "ChangePasswordRequest")
record ChangePasswordRequest(
        @NotNull @Size(min = 1, max = 128)
        @Schema(description = "openapi.troca.currentPassword", minLength = 1, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String currentPassword,
        @NotNull @Size(min = 12, max = 128)
        @Schema(description = "openapi.troca.newPassword", minLength = 12, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[]";
    }
}
