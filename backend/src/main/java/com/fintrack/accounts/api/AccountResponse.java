package com.fintrack.accounts.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "AccountResponse")
record AccountResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.contas.type", requiredMode = Schema.RequiredMode.REQUIRED)
        AccountType type,
        @Schema(description = "openapi.contas.name", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "openapi.contas.institutionId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID institutionId,
        @Schema(description = "openapi.contas.numberLast4") @JsonInclude(JsonInclude.Include.NON_NULL)
        String numberLast4,
        @Schema(description = "openapi.contas.openingBalance", requiredMode = Schema.RequiredMode.REQUIRED)
        Money openingBalance,
        @Schema(description = "openapi.contas.balance", requiredMode = Schema.RequiredMode.REQUIRED)
        Money balance,
        @Schema(description = "openapi.contas.creditLimit") @JsonInclude(JsonInclude.Include.NON_NULL)
        Money creditLimit,
        @Schema(description = "openapi.contas.closingDay") @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer closingDay,
        @Schema(description = "openapi.contas.dueDay") @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer dueDay,
        @Schema(description = "openapi.contas.version", requiredMode = Schema.RequiredMode.REQUIRED)
        long version,
        @Schema(description = "openapi.contas.createdAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt,
        @Schema(description = "openapi.contas.bankConnectionId") @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID bankConnectionId) {

    static AccountResponse de(AccountView c) {
        return new AccountResponse(c.id(), c.type(), c.name(), c.institutionId(), c.numberLast4(), c.openingBalance(),
                c.balance(), c.creditLimit(), c.closingDay(), c.dueDay(), c.version(), c.createdAt(),
                c.bankConnectionId());
    }

    @Override
    public String toString() {
        return "AccountResponse[id=" + id + "]";
    }
}
