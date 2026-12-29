package com.fintrack.users.api.admin;

import com.fintrack.users.application.port.in.ListUsers;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Uma conta vista pela administração. */
@Schema(name = "AdminUserResponse")
record AdminUserResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.eu.email", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "ana@exemplo.com")
        String email,
        @Schema(description = "openapi.eu.displayName", requiredMode = Schema.RequiredMode.REQUIRED, example = "Ana")
        String displayName,
        @Schema(description = "openapi.eu.roles", requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> roles,
        @Schema(description = "openapi.admin.usuarios.status", requiredMode = Schema.RequiredMode.REQUIRED)
        ListUsers.Status status,
        @Schema(description = "openapi.admin.usuarios.createdAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt) {

    AdminUserResponse {
        roles = List.copyOf(roles);
    }

    static AdminUserResponse de(ListUsers.User usuario) {
        return new AdminUserResponse(usuario.id(), usuario.email(), usuario.displayName(), usuario.roles(),
                usuario.status(), usuario.createdAt());
    }

    @Override
    public String toString() {
        return "AdminUserResponse[id=" + id + "]";
    }
}
