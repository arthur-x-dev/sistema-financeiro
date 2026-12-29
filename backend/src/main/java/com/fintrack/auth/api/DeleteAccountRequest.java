package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** O corpo da exclusão da conta. */
@Schema(name = "DeleteAccountRequest")
record DeleteAccountRequest(
        @NotNull @Size(min = 1, max = 128)
        @Schema(description = "openapi.exclusao.currentPassword", minLength = 1, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String currentPassword) {

    @Override
    public String toString() {
        return "DeleteAccountRequest[]";
    }
}
