package com.fintrack.users.api;

import com.fintrack.users.application.port.in.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** O perfil do próprio usuário. */
@Schema(name = "MeResponse")
record MeResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.eu.email", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "ana@exemplo.com")
        String email,
        @Schema(description = "openapi.eu.displayName", requiredMode = Schema.RequiredMode.REQUIRED, example = "Ana")
        String displayName,
        @Schema(description = "openapi.eu.roles", requiredMode = Schema.RequiredMode.REQUIRED)
        List<String> roles,
        @Schema(description = "openapi.eu.locale", requiredMode = Schema.RequiredMode.REQUIRED, example = "pt-BR")
        String locale,
        @Schema(description = "openapi.eu.timezone", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "America/Sao_Paulo")
        String timezone) {

    static MeResponse de(UserProfile perfil) {
        return new MeResponse(perfil.id(), perfil.email(), perfil.displayName(), perfil.roles(), perfil.locale(),
                perfil.timezone());
    }

    @Override
    public String toString() {
        return "MeResponse[id=" + id + "]";
    }
}
