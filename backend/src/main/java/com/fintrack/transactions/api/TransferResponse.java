package com.fintrack.transactions.api;

import com.fintrack.transactions.application.port.in.Transfer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** O {@code toString} de cada perna traz só o id. */
@Schema(name = "TransferResponse")
record TransferResponse(
        @Schema(description = "openapi.transferencias.transferGroupId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID transferGroupId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        TransactionResponse debit,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        TransactionResponse credit) {

    static TransferResponse de(Transfer t) {
        return new TransferResponse(t.transferGroupId(), TransactionResponse.de(t.debit()),
                TransactionResponse.de(t.credit()));
    }
}
