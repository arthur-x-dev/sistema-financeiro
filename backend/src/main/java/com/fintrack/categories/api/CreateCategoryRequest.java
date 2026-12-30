package com.fintrack.categories.api;

import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/** {@code kind} é texto para o nome ser exato e {@code TRANSFER} ficar fora do contrato. */
@Schema(name = "CreateCategoryRequest")
record CreateCategoryRequest(
        @NotNull(message = "{validation.categoria-nome}")
        @Size(min = 1, max = 60, message = "{validation.categoria-nome}")
        @NomeDeExibicao(message = "{validation.categoria-nome}")
        @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.categorias.name", minLength = 1, maxLength = 60,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "Pets")
        String name,
        @NotNull(message = "{validation.categoria-tipo}")
        @Pattern(regexp = "EXPENSE|INCOME", message = "{validation.categoria-tipo}")
        @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.categorias.pedido.kind", allowableValues = {"EXPENSE", "INCOME"},
                requiredMode = Schema.RequiredMode.REQUIRED, example = "EXPENSE")
        String kind,
        @Schema(description = "openapi.categorias.parentId")
        UUID parentId) {

    CreateCategoryRequest {
        name = name == null ? null : name.strip();
    }
}
