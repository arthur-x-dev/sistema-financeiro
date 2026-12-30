package com.fintrack.categories.application.port.in;

import java.util.UUID;

/** Uma regra da pessoa: o texto que o campo tem de trazer para o lançamento receber a categoria. */
public record CategoryRule(UUID id, MatchField matchField, MatchType matchType, String pattern, UUID categoryId,
        int priority, Source source, long version) {

    public enum MatchField { MERCHANT, DESCRIPTION }

    public enum MatchType { EQUALS, CONTAINS, STARTS_WITH }

    /** Na ordem de vitória: a escrita pela pessoa ganha da aprendida. */
    public enum Source { USER, LEARNED }

    /** Sem o padrão, que é texto da pessoa. */
    @Override
    public String toString() {
        return "CategoryRule[id=" + id + ", matchField=" + matchField + ", matchType=" + matchType + ", categoryId="
                + categoryId + ", priority=" + priority + ", source=" + source + ", version=" + version + "]";
    }
}
