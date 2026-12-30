package com.fintrack.categories.api;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Campo ausente fica como está e {@code null} é recusado. Não é um record porque só o setter, chamado apenas quando o
 * campo vem, distingue o ausente do nulo.
 */
@Schema(name = "UpdateCategoryRuleRequest")
class UpdateCategoryRuleRequest {

    @Schema(description = "openapi.regras.matchField")
    private CategoryRule.MatchField matchField;

    @Schema(description = "openapi.regras.matchType")
    private CategoryRule.MatchType matchType;

    @NomeDeExibicao(message = "{validation.regra-padrao}")
    @Schema(description = "openapi.regras.pattern", minLength = 3, maxLength = 100, example = "padaria")
    private String pattern;

    @Schema(description = "openapi.regras.categoryId")
    private UUID categoryId;

    @Min(value = 0, message = "{validation.regra-prioridade}")
    @Max(value = 1000, message = "{validation.regra-prioridade}")
    @Schema(description = "openapi.regras.priority", minimum = "0", maximum = "1000", example = "10")
    private Integer priority;

    public CategoryRule.MatchField getMatchField() {
        return matchField;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaDeRegra.Campo.class)
    public void setMatchField(CategoryRule.MatchField matchField) {
        this.matchField = matchField;
    }

    public CategoryRule.MatchType getMatchType() {
        return matchType;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaDeRegra.Tipo.class)
    public void setMatchType(CategoryRule.MatchType matchType) {
        this.matchType = matchType;
    }

    public String getPattern() {
        return pattern;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = TextoEstrito.class)
    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setCategoryId(UUID categoryId) {
        this.categoryId = categoryId;
    }

    public Integer getPriority() {
        return priority;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaDeRegra.Inteiro.class)
    public void setPriority(Integer priority) {
        this.priority = priority;
    }

    boolean semCampos() {
        return matchField == null && matchType == null && pattern == null && categoryId == null && priority == null;
    }
}
