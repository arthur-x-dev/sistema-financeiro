package com.fintrack.categories.application.port.in;

import java.util.UUID;

public interface CreateCategoryRule {

    CategoryRule create(Command command);

    /** {@code pattern} como a pessoa o mandou: quem normaliza é o caso de uso. */
    record Command(UUID userId, CategoryRule.MatchField matchField, CategoryRule.MatchType matchType, String pattern,
            UUID categoryId, int priority, String ip) {

        /** Sem o padrão e sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", matchField=" + matchField + ", matchType=" + matchType
                    + ", categoryId=" + categoryId + ", priority=" + priority + "]";
        }
    }
}
