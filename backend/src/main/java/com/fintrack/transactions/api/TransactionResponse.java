package com.fintrack.transactions.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.domain.Direction;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(name = "TransactionResponse")
record TransactionResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.transacoes.accountId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID accountId,
        @Schema(description = "openapi.transacoes.amount", requiredMode = Schema.RequiredMode.REQUIRED)
        Money amount,
        @Schema(description = "openapi.transacoes.direction", requiredMode = Schema.RequiredMode.REQUIRED)
        Direction direction,
        @Schema(description = "openapi.transacoes.status", requiredMode = Schema.RequiredMode.REQUIRED)
        Transaction.Status status,
        @Schema(description = "openapi.transacoes.bookedAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant bookedAt,
        @Schema(description = "openapi.transacoes.description", requiredMode = Schema.RequiredMode.REQUIRED)
        String description,
        @Schema(description = "openapi.transacoes.merchantName") @JsonInclude(JsonInclude.Include.NON_NULL)
        String merchantName,
        @Schema(description = "openapi.transacoes.categoryId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID categoryId,
        @Schema(description = "openapi.transacoes.categorySource", requiredMode = Schema.RequiredMode.REQUIRED)
        Transaction.CategorySource categorySource,
        @Schema(description = "openapi.transacoes.origin", requiredMode = Schema.RequiredMode.REQUIRED)
        Transaction.Origin origin,
        @Schema(description = "openapi.transacoes.notes") @JsonInclude(JsonInclude.Include.NON_NULL)
        String notes,
        @Schema(description = "openapi.transacoes.international", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean international,
        @Schema(description = "openapi.transacoes.version", requiredMode = Schema.RequiredMode.REQUIRED)
        long version,
        @Schema(description = "openapi.transacoes.createdAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt,
        @ArraySchema(arraySchema = @Schema(description = "openapi.transacoes.tags-resposta",
                requiredMode = Schema.RequiredMode.REQUIRED))
        List<String> tags,
        @Schema(description = "openapi.transacoes.transferGroupId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID transferGroupId,
        @Schema(description = "openapi.transacoes.installmentGroupId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID installmentGroupId,
        @Schema(description = "openapi.transacoes.installmentNumber") @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer installmentNumber,
        @Schema(description = "openapi.transacoes.installmentTotal") @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer installmentTotal,
        @Schema(description = "openapi.transacoes.recurrenceId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID recurrenceId) {

    TransactionResponse {
        tags = List.copyOf(tags);
    }

    static TransactionResponse de(Transaction t) {
        Transaction.Installment parcela = t.installment();
        return new TransactionResponse(t.id(), t.accountId(), t.amount(), t.direction(), t.status(), t.bookedAt(),
                t.description(), t.merchantName(), t.categoryId(), t.categorySource(), t.origin(), t.notes(),
                t.international(), t.version(), t.createdAt(), t.tags(),
                t.transferGroupId(), parcela == null ? null : parcela.groupId(),
                parcela == null ? null : parcela.number(), parcela == null ? null : parcela.total(),
                t.occurrence() == null ? null : t.occurrence().recurrenceId());
    }

    @Override
    public String toString() {
        return "TransactionResponse[id=" + id + "]";
    }
}
