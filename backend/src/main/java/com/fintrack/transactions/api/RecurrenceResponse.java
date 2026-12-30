package com.fintrack.transactions.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(name = "RecurrenceResponse")
record RecurrenceResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.recorrencias.accountId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID accountId,
        @Schema(description = "openapi.recorrencias.amount", requiredMode = Schema.RequiredMode.REQUIRED)
        Money amount,
        @Schema(description = "openapi.recorrencias.direction", requiredMode = Schema.RequiredMode.REQUIRED)
        Direction direction,
        @Schema(description = "openapi.recorrencias.description", requiredMode = Schema.RequiredMode.REQUIRED)
        String description,
        @Schema(description = "openapi.recorrencias.merchantName") @JsonInclude(JsonInclude.Include.NON_NULL)
        String merchantName,
        @Schema(description = "openapi.recorrencias.categoryId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID categoryId,
        @Schema(description = "openapi.recorrencias.frequency", requiredMode = Schema.RequiredMode.REQUIRED)
        Frequency frequency,
        @Schema(description = "openapi.recorrencias.nextDate") @JsonInclude(JsonInclude.Include.NON_NULL)
        LocalDate nextDate,
        @Schema(description = "openapi.recorrencias.endDate") @JsonInclude(JsonInclude.Include.NON_NULL)
        LocalDate endDate,
        @Schema(description = "openapi.recorrencias.version", requiredMode = Schema.RequiredMode.REQUIRED)
        long version,
        @Schema(description = "openapi.recorrencias.createdAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt) {

    static RecurrenceResponse de(Recurrence r) {
        return new RecurrenceResponse(r.id(), r.accountId(), r.amount(), r.direction(), r.description(),
                r.merchantName(), r.categoryId(), r.schedule().frequency(), r.ended() ? null : r.nextDate(),
                r.endDate(), r.version(), r.createdAt());
    }

    @Override
    public String toString() {
        return "RecurrenceResponse[id=" + id + "]";
    }
}
