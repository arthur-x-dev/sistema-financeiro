package com.fintrack.transactions.api;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(name = "CreateTransferRequest")
record CreateTransferRequest(
        @NotNull
        @Schema(description = "openapi.transferencias.fromAccountId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID fromAccountId,
        @NotNull
        @Schema(description = "openapi.transferencias.toAccountId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID toAccountId,
        @NotNull
        @Schema(description = "openapi.transferencias.amount", requiredMode = Schema.RequiredMode.REQUIRED)
        Money amount,
        @NotNull @JsonDeserialize(using = EntradaEstrita.Instante.class)
        @Schema(description = "openapi.transferencias.bookedAt", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "2026-01-10T12:00:00Z")
        Instant bookedAt,
        @NotNull @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.transacoes.description", minLength = 1, maxLength = 100,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "Reserva mensal")
        String description) {

    CreateTransferRequest {
        description = description == null ? null : description.strip();
    }

    @Override
    public String toString() {
        return "CreateTransferRequest[fromAccountId=" + fromAccountId + ", toAccountId=" + toAccountId + "]";
    }
}
