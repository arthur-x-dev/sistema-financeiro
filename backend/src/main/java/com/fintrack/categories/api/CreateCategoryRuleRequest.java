package com.fintrack.categories.api;

import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/** O mínimo de 3 do padrão vale depois de normalizar, e por isso quem o confere é o caso de uso. */
@Schema(name = "CreateCategoryRuleRequest")
record CreateCategoryRuleRequest(
        @NotNull(message = "{validation.regra-campo}")
        @JsonDeserialize(using = EntradaDeRegra.Campo.class)
        @Schema(description = "openapi.regras.matchField", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "DESCRIPTION")
        CategoryRule.MatchField matchField,
        @NotNull(message = "{validation.regra-tipo}")
        @JsonDeserialize(using = EntradaDeRegra.Tipo.class)
        @Schema(description = "openapi.regras.matchType", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "CONTAINS")
        CategoryRule.MatchType matchType,
        @NotNull(message = "{validation.regra-padrao}")
        @NomeDeExibicao(message = "{validation.regra-padrao}")
        @JsonDeserialize(using = TextoEstrito.class)
        @Schema(description = "openapi.regras.pattern", minLength = 3, maxLength = 100,
                requiredMode = Schema.RequiredMode.REQUIRED, example = "padaria")
        String pattern,
        @NotNull(message = "{validation.regra-categoria}")
        @Schema(description = "openapi.regras.categoryId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID categoryId,
        @Min(value = 0, message = "{validation.regra-prioridade}")
        @Max(value = 1000, message = "{validation.regra-prioridade}")
        @JsonDeserialize(using = EntradaDeRegra.Inteiro.class)
        @Schema(description = "openapi.regras.priority", minimum = "0", maximum = "1000", defaultValue = "100")
        Integer priority) {

    private static final int PRIORIDADE_PADRAO = 100;

    int prioridadeOuPadrao() {
        return priority == null ? PRIORIDADE_PADRAO : priority;
    }

    /** Sem o padrão. */
    @Override
    public String toString() {
        return "CreateCategoryRuleRequest[matchField=" + matchField + ", matchType=" + matchType + "]";
    }
}
