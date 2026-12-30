package com.fintrack.transactions.api.attachments;

import io.swagger.v3.oas.annotations.media.Schema;

/** Só descreve o corpo do envio no OpenAPI: o controller lê a parte direto do pedido. */
@Schema(name = "EnvioDeComprovante")
record AttachmentUpload(
        @Schema(description = "openapi.anexos.file", type = "string", format = "binary",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String file) {
}
