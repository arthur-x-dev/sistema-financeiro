package com.fintrack.integrations.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fintrack.integrations.application.port.in.StartConnection;
import io.swagger.v3.oas.annotations.media.Schema;

/** A conexão recém-criada: os campos da leitura e o {@code handoff}, que só sai aqui. */
@Schema(name = "StartedBankConnectionResponse")
record StartedBankConnectionResponse(
        @JsonUnwrapped
        BankConnectionResponse connection,
        @Schema(description = "openapi.conexoes.handoff", requiredMode = Schema.RequiredMode.REQUIRED)
        HandoffResponse handoff) {

    static StartedBankConnectionResponse de(StartConnection.Result r) {
        return new StartedBankConnectionResponse(BankConnectionResponse.de(r.connection()),
                HandoffResponse.de(r.handoff()));
    }

    /** Sem o {@code handoff}. */
    @Override
    public String toString() {
        return "StartedBankConnectionResponse[id=" + connection.id() + "]";
    }
}
