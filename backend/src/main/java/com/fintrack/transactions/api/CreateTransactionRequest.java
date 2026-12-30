package com.fintrack.transactions.api;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import com.fintrack.transactions.domain.Direction;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(name = "CreateTransactionRequest")
record CreateTransactionRequest(
        @NotNull
        @Schema(description = "openapi.transacoes.accountId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID accountId,
        @NotNull
        @Schema(description = "openapi.transacoes.amount", requiredMode = Schema.RequiredMode.REQUIRED)
        Money amount,
        @NotNull @JsonDeserialize(using = EntradaEstrita.Sentido.class)
        @Schema(description = "openapi.transacoes.direction", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "DEBIT")
        Direction direction,
        @NotNull @JsonDeserialize(using = EntradaEstrita.Instante.class)
        @Schema(description = "openapi.transacoes.bookedAt", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "2026-01-10T12:00:00Z")
        Instant bookedAt,
        @NotNull @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.transacoes.description", minLength = 1, maxLength = 100,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "Compra no mercado")
        String description,
        @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.transacoes.merchantName", minLength = 1, maxLength = 100, example = "Mercado")
        String merchantName,
        @Schema(description = "openapi.transacoes.categoryId")
        UUID categoryId,
        @Size(max = 500, message = "{validation.nota}") @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.transacoes.notes", maxLength = 500)
        String notes,
        @JsonDeserialize(using = EntradaEstrita.Booleano.class)
        @Schema(description = "openapi.transacoes.international", defaultValue = "false")
        Boolean international,
        @ListaDeTags @JsonDeserialize(using = EntradaEstrita.Tags.class)
        @ArraySchema(maxItems = ListaDeTags.MAXIMO,
                arraySchema = @Schema(description = "openapi.transacoes.tags"),
                schema = @Schema(type = "string", minLength = 1, maxLength = TextoDeTag.MAXIMO, example = "viagem"))
        List<String> tags,
        @Min(value = 2, message = "{validation.parcelas}") @Max(value = 48, message = "{validation.parcelas}")
        @JsonDeserialize(using = EntradaEstrita.Inteiro.class)
        @Schema(description = "openapi.transacoes.installments", example = "3")
        Integer installments) {

    CreateTransactionRequest {
        description = description == null ? null : description.strip();
        merchantName = merchantName == null ? null : merchantName.strip();
        tags = tags == null ? List.of() : List.copyOf(tags);
    }

    @Override
    public String toString() {
        return "CreateTransactionRequest[accountId=" + accountId + "]";
    }
}
