package com.fintrack.transactions.api;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(name = "CreateRecurrenceRequest")
record CreateRecurrenceRequest(
        @NotNull
        @Schema(description = "openapi.recorrencias.accountId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID accountId,
        @NotNull
        @Schema(description = "openapi.recorrencias.amount", requiredMode = Schema.RequiredMode.REQUIRED)
        Money amount,
        @NotNull @JsonDeserialize(using = EntradaEstrita.Sentido.class)
        @Schema(description = "openapi.recorrencias.direction", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "DEBIT")
        Direction direction,
        @NotNull @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.recorrencias.description", minLength = 1, maxLength = 100,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "Aluguel")
        String description,
        @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.recorrencias.merchantName", minLength = 1, maxLength = 100,
                example = "Academia")
        String merchantName,
        @Schema(description = "openapi.recorrencias.categoryId")
        UUID categoryId,
        @NotNull @JsonDeserialize(using = EntradaEstrita.Periodicidade.class)
        @Schema(description = "openapi.recorrencias.frequency", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "MONTHLY")
        Frequency frequency,
        // sem exemplo nos dias: o YAML publicado o leria como data, e a conferência do snapshot acusaria diferença
        @NotNull @JsonDeserialize(using = EntradaEstrita.Dia.class)
        @Schema(description = "openapi.recorrencias.startDate", requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate startDate,
        @JsonDeserialize(using = EntradaEstrita.Dia.class)
        @Schema(description = "openapi.recorrencias.endDate")
        LocalDate endDate) {

    CreateRecurrenceRequest {
        description = description == null ? null : description.strip();
        merchantName = merchantName == null ? null : merchantName.strip();
    }

    @Override
    public String toString() {
        return "CreateRecurrenceRequest[accountId=" + accountId + "]";
    }
}
