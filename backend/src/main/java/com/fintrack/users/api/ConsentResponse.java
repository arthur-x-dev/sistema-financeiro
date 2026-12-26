package com.fintrack.users.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.ConsentState;
import com.fintrack.users.application.port.in.ConsentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** A situação de uma finalidade; o que não existe fica fora do corpo. */
@Schema(name = "ConsentResponse")
@JsonInclude(JsonInclude.Include.NON_NULL)
record ConsentResponse(
        @Schema(description = "openapi.consentimento.purpose", requiredMode = Schema.RequiredMode.REQUIRED)
        ConsentPurpose purpose,
        @Schema(description = "openapi.consentimento.status", requiredMode = Schema.RequiredMode.REQUIRED)
        ConsentStatus status,
        @Schema(description = "openapi.consentimento.mandatory", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean mandatory,
        @Schema(description = "openapi.consentimento.policyVersion", example = "v1")
        String policyVersion,
        @Schema(description = "openapi.consentimento.grantedAt")
        Instant grantedAt,
        @Schema(description = "openapi.consentimento.revokedAt")
        Instant revokedAt) {

    static ConsentResponse de(ConsentState situacao) {
        return new ConsentResponse(situacao.purpose(), situacao.status(), situacao.purpose().mandatory(),
                situacao.policyVersion(), situacao.grantedAt(), situacao.revokedAt());
    }
}
