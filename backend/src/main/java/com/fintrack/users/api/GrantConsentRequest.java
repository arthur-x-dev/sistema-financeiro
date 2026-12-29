package com.fintrack.users.api;

import com.fintrack.shared.web.TextoEstrito;
import com.fintrack.users.application.port.in.ConsentPurpose;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** O corpo da concessão. A versão é a do texto que o cliente mostrou, e não a que o servidor acha que ele mostrou. */
@Schema(name = "GrantConsentRequest")
record GrantConsentRequest(
        @NotNull @JsonDeserialize(using = FinalidadeExata.class)
        @Schema(description = "openapi.consentimento.purpose", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "BANK_SHARING")
        ConsentPurpose purpose,
        @NotBlank @Size(min = 1, max = 100) @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.consentimento.pedido.policyVersion", minLength = 1, maxLength = 100,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "v1")
        String policyVersion) {
}
