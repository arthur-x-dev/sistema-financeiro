package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** O corpo da redefinição. A política da senha é a do cadastro e é cobrada antes de gastar o token. */
@Schema(name = "ResetPasswordRequest")
record ResetPasswordRequest(
        @NotBlank @Size(min = 1, max = 128)
        @Schema(description = "openapi.redefinir.token", minLength = 1, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED)
        String token,
        @NotNull @Size(min = 12, max = 128)
        @Schema(description = "openapi.redefinir.password", minLength = 12, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String password) {

    @Override
    public String toString() {
        return "ResetPasswordRequest[]";
    }
}
