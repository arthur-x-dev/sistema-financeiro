package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * O corpo do login. O e-mail malformado é recusado aqui e não chega ao banco. O máximo da senha limita o que chega ao
 * Argon2; ela só não pode ser vazia (só de espaços vale), porque a política de senha é do cadastro.
 */
@Schema(name = "LoginRequest")
record LoginRequest(
        @NotBlank @Email @Size(min = 1, max = 254)
        @Schema(description = "openapi.login.email", minLength = 1, maxLength = 254,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "ana@exemplo.com", format = "email")
        String email,
        @NotNull @Size(min = 1, max = 128)
        @Schema(description = "openapi.login.password", minLength = 1, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String password) {

    @Override
    public String toString() {
        return "LoginRequest[]";
    }
}
