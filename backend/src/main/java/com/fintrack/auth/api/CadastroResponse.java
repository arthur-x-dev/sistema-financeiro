package com.fintrack.auth.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** O usuário cadastrado: nada de senha, hash nem token. */
@Schema(name = "CadastroResponse")
record CadastroResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "ana@exemplo.com") String email,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "Ana") String displayName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "openapi.cadastro.roles") List<String> roles) {

    CadastroResponse {
        roles = List.copyOf(roles);
    }
}
