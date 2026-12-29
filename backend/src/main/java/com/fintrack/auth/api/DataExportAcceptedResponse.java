package com.fintrack.auth.api;

import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** O pedido de exportação aceito; os dados saem pelo {@code GET}. */
@Schema(name = "DataExportAcceptedResponse")
record DataExportAcceptedResponse(
        @Schema(description = "openapi.exportacao.id", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.exportacao.status", requiredMode = Schema.RequiredMode.REQUIRED)
        DataExportStatus status,
        @Schema(description = "openapi.exportacao.requestedAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant requestedAt) {

    static DataExportAcceptedResponse de(DataExport export) {
        return new DataExportAcceptedResponse(export.id(), export.status(), export.requestedAt());
    }
}
