package com.fintrack.auth.api;

import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import com.fintrack.users.application.port.in.ConsentPurpose;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;
import tools.jackson.databind.annotation.JsonDeserialize;

/** O corpo do cadastro. Campo desconhecido é 400 (ADR-0002 M5); os limites daqui são os do contrato. */
@Schema(name = "CadastroRequest")
record CadastroRequest(
        @NotBlank @Email @Size(min = 1, max = 254)
        @Schema(description = "openapi.cadastro.email", format = "email", minLength = 1, maxLength = 254,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "ana@exemplo.com")
        String email,
        @NotNull @Size(min = 12, max = 128)
        @Schema(description = "openapi.cadastro.password", minLength = 12, maxLength = 128,
                requiredMode = Schema.RequiredMode.REQUIRED, format = "password")
        String password,
        @NotNull @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.cadastro.displayName", minLength = 1, maxLength = 100, requiredMode = Schema.RequiredMode.REQUIRED,
                example = "Ana")
        String displayName,
        @NotNull @ConsentimentosObrigatorios
        @ArraySchema(uniqueItems = true, arraySchema = @Schema(description = "openapi.cadastro.consents",
                requiredMode = Schema.RequiredMode.REQUIRED),
                schema = @Schema(type = "string", allowableValues = {"TERMS", "DATA_PROCESSING"}))
        Set<ConsentPurpose> consents) {

    /** O nome sem os espaços das pontas, como na edição do perfil; ausente segue nulo, para o {@code @NotNull} recusar. */
    CadastroRequest {
        displayName = displayName == null ? null : displayName.strip();
    }

    @Override
    public String toString() {
        return "CadastroRequest[]";
    }
}
