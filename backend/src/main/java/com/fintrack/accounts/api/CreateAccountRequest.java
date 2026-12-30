package com.fintrack.accounts.api;

import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(name = "CreateAccountRequest")
record CreateAccountRequest(
        @NotNull @JsonDeserialize(using = EntradaEstrita.Tipo.class)
        @Schema(description = "openapi.contas.type", requiredMode = Schema.RequiredMode.REQUIRED, example = "CHECKING")
        AccountType type,
        @NotNull @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.contas.name", minLength = 1, maxLength = 100,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "Conta corrente")
        String name,
        @NotNull
        @Schema(description = "openapi.contas.openingBalance", requiredMode = Schema.RequiredMode.REQUIRED)
        Money openingBalance,
        @Schema(description = "openapi.contas.institutionId")
        UUID institutionId,
        @Pattern(regexp = "^[0-9]{4}$", message = "{validation.quatro-digitos}")
        @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.contas.numberLast4", example = "1234")
        String numberLast4,
        @Schema(description = "openapi.contas.creditLimit")
        Money creditLimit,
        @Min(1) @Max(31) @JsonDeserialize(using = EntradaEstrita.Inteiro.class)
        @Schema(description = "openapi.contas.closingDay", minimum = "1", maximum = "31")
        Integer closingDay,
        @Min(1) @Max(31) @JsonDeserialize(using = EntradaEstrita.Inteiro.class)
        @Schema(description = "openapi.contas.dueDay", minimum = "1", maximum = "31")
        Integer dueDay) {

    CreateAccountRequest {
        name = name == null ? null : name.strip();
    }

    @Override
    public String toString() {
        return "CreateAccountRequest[type=" + type + "]";
    }
}
