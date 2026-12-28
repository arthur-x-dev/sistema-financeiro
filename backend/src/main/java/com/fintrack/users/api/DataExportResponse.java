package com.fintrack.users.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** Um pedido de exportação; o que ainda não existe fica fora do corpo. */
@Schema(name = "DataExportResponse")
@JsonInclude(JsonInclude.Include.NON_NULL)
record DataExportResponse(
        @Schema(description = "openapi.exportacao.id", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.exportacao.status", requiredMode = Schema.RequiredMode.REQUIRED)
        DataExportStatus status,
        @Schema(description = "openapi.exportacao.requestedAt", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant requestedAt,
        @Schema(description = "openapi.exportacao.completedAt")
        Instant completedAt,
        @Schema(description = "openapi.exportacao.expiresAt")
        Instant expiresAt,
        // o JSON já vem montado do banco: vai como está, sem virar texto escapado
        @JsonRawValue
        @Schema(description = "openapi.exportacao.data", types = "object")
        String data) {

    static DataExportResponse de(DataExport export) {
        return new DataExportResponse(export.id(), export.status(), export.requestedAt(), export.completedAt(),
                export.expiresAt(), export.data());
    }

    /** Sem os dados. */
    @Override
    public String toString() {
        return "DataExportResponse[id=" + id + ", status=" + status + "]";
    }
}
