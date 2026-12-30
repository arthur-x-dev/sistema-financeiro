package com.fintrack.transactions.api.attachments;

import com.fintrack.transactions.application.attachments.Attachment;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** O comprovante como o cliente o vê: sem caminho no disco nem resumo do conteúdo. */
@Schema(name = "Comprovante")
public record AttachmentResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID transactionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fileName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"application/pdf", "image/png", "image/jpeg"}) String contentType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long size,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {

    static AttachmentResponse de(Attachment anexo) {
        return new AttachmentResponse(anexo.id(), anexo.transactionId(), anexo.fileName(), anexo.contentType(),
                anexo.sizeBytes(), anexo.createdAt());
    }

    @Override
    public String toString() {
        return "AttachmentResponse[id=" + id + ", transactionId=" + transactionId + "]";
    }
}
