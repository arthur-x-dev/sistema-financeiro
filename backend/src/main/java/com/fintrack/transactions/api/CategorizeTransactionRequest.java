package com.fintrack.transactions.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

@Schema(name = "CategorizeTransactionRequest")
record CategorizeTransactionRequest(
        @NotNull
        @Schema(description = "openapi.transacoes.categoryId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID categoryId) {
}
