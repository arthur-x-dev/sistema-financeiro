package com.fintrack.categories.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fintrack.categories.application.port.in.Category;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** {@code parentId} fica fora do corpo na categoria raiz. */
@Schema(name = "CategoryResponse")
@JsonInclude(JsonInclude.Include.NON_NULL)
record CategoryResponse(
        @Schema(description = "openapi.categorias.id", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.categorias.name", requiredMode = Schema.RequiredMode.REQUIRED)
        String name,
        @Schema(description = "openapi.categorias.kind", requiredMode = Schema.RequiredMode.REQUIRED)
        Category.Kind kind,
        @Schema(description = "openapi.categorias.parentId")
        UUID parentId,
        @Schema(description = "openapi.categorias.system", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean system,
        @Schema(description = "openapi.categorias.version", requiredMode = Schema.RequiredMode.REQUIRED)
        long version) {

    static CategoryResponse de(Category c) {
        return new CategoryResponse(c.id(), c.name(), c.kind(), c.parentId(), c.system(), c.version());
    }

    /** Sem o nome. */
    @Override
    public String toString() {
        return "CategoryResponse[id=" + id + ", kind=" + kind + ", version=" + version + "]";
    }
}
