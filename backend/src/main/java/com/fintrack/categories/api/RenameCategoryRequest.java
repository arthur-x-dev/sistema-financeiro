package com.fintrack.categories.api;

import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Só o nome muda: {@code kind} e {@code parentId} são campos desconhecidos. */
@Schema(name = "RenameCategoryRequest")
record RenameCategoryRequest(
        @NotNull(message = "{validation.categoria-nome}")
        @Size(min = 1, max = 60, message = "{validation.categoria-nome}")
        @NomeDeExibicao(message = "{validation.categoria-nome}")
        @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.categorias.name", minLength = 1, maxLength = 60,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "Bichos")
        String name) {

    RenameCategoryRequest {
        name = name == null ? null : name.strip();
    }
}
