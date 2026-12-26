package com.fintrack.users.api;

import com.fintrack.users.application.port.in.ConsentOverview;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** A situação de todas as finalidades e a versão vigente da política. */
@Schema(name = "ConsentsResponse")
record ConsentsResponse(
        @Schema(description = "openapi.consentimento.currentPolicyVersion",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "v1")
        String currentPolicyVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<ConsentResponse> consents) {

    ConsentsResponse {
        consents = List.copyOf(consents);
    }

    static ConsentsResponse de(ConsentOverview visto) {
        return new ConsentsResponse(visto.currentPolicyVersion(),
                visto.consents().stream().map(ConsentResponse::de).toList());
    }
}
