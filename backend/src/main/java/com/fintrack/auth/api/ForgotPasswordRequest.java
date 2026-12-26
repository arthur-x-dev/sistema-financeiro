package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** O corpo do pedido de redefinição. */
@Schema(name = "ForgotPasswordRequest")
record ForgotPasswordRequest(
        @NotBlank @Email @Size(min = 1, max = 254)
        @Schema(description = "openapi.esqueci.email", minLength = 1, maxLength = 254,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "ana@exemplo.com", format = "email")
        String email) {

    @Override
    public String toString() {
        return "ForgotPasswordRequest[]";
    }
}
