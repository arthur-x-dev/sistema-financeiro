package com.fintrack.shared.openapi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * O esquema ÚNICO de erro do contrato (ADR-0001 seção 2, ADR-0004 seção 4): {@code application/problem+json}, com o
 * {@code type} descrito por {@code pattern} e nunca por {@code enum} (código novo pela regra C5 não pode virar quebra no
 * oasdiff). Só descreve o corpo no OpenAPI; quem monta o erro de verdade é a {@code FabricaDeProblemas}.
 */
@Schema(name = "Problema", description = "openapi.problema")
public record Problema(
        @Schema(description = "openapi.problema.type",
                pattern = "^urn:fintrack:problem:[a-z]+(-[a-z]+)*$", requiredMode = Schema.RequiredMode.REQUIRED)
        String type,
        @Schema(description = "openapi.problema.title", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "openapi.problema.status", requiredMode = Schema.RequiredMode.REQUIRED)
        int status,
        @Schema(description = "openapi.problema.detail", requiredMode = Schema.RequiredMode.REQUIRED)
        String detail,
        @Schema(description = "openapi.problema.instance", requiredMode = Schema.RequiredMode.REQUIRED)
        String instance,
        @Schema(description = "openapi.problema.correlationId",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String correlationId,
        @Schema(description = "openapi.problema.errors")
        List<ErroDeCampo> errors) {

    public Problema {
        errors = errors == null ? null : List.copyOf(errors);
    }

    /** Um erro de campo. */
    @Schema(name = "ErroDeCampo")
    public record ErroDeCampo(
            @Schema(description = "openapi.problema.field", requiredMode = Schema.RequiredMode.REQUIRED)
            String field,
            @Schema(description = "openapi.problema.message", requiredMode = Schema.RequiredMode.REQUIRED)
            String message) {
    }
}
