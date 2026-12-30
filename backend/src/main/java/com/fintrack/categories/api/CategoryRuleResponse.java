package com.fintrack.categories.api;

import com.fintrack.categories.application.port.in.CategoryRule;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(name = "CategoryRuleResponse")
record CategoryRuleResponse(
        @Schema(description = "openapi.regras.id", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "openapi.regras.matchField", requiredMode = Schema.RequiredMode.REQUIRED)
        CategoryRule.MatchField matchField,
        @Schema(description = "openapi.regras.matchType", requiredMode = Schema.RequiredMode.REQUIRED)
        CategoryRule.MatchType matchType,
        @Schema(description = "openapi.regras.resposta.pattern", requiredMode = Schema.RequiredMode.REQUIRED)
        String pattern,
        @Schema(description = "openapi.regras.categoryId", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID categoryId,
        @Schema(description = "openapi.regras.priority", requiredMode = Schema.RequiredMode.REQUIRED)
        int priority,
        @Schema(description = "openapi.regras.source", requiredMode = Schema.RequiredMode.REQUIRED)
        CategoryRule.Source source,
        @Schema(description = "openapi.regras.version", requiredMode = Schema.RequiredMode.REQUIRED)
        long version) {

    static CategoryRuleResponse de(CategoryRule r) {
        return new CategoryRuleResponse(r.id(), r.matchField(), r.matchType(), r.pattern(), r.categoryId(),
                r.priority(), r.source(), r.version());
    }

    /** Sem o padrão. */
    @Override
    public String toString() {
        return "CategoryRuleResponse[id=" + id + ", version=" + version + "]";
    }
}
