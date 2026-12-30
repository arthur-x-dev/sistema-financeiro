package com.fintrack.transactions.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "TagResponse")
record TagResponse(
        @Schema(description = "openapi.tags.name", requiredMode = Schema.RequiredMode.REQUIRED)
        String name) {

    /** Sem o texto da pessoa. */
    @Override
    public String toString() {
        return "TagResponse[]";
    }
}
