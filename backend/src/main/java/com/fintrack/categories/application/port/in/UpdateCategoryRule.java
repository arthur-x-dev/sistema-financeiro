package com.fintrack.categories.application.port.in;

import java.util.UUID;

/** Muda só o que vem; a regra editada passa a ser da pessoa. */
public interface UpdateCategoryRule {

    CategoryRule update(Command command);

    /** O campo nulo fica como está. */
    record Command(UUID userId, UUID id, long version, CategoryRule.MatchField matchField,
            CategoryRule.MatchType matchType, String pattern, UUID categoryId, Integer priority, String ip) {

        /** Sem o padrão e sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", id=" + id + ", version=" + version + ", matchField=" + matchField
                    + ", matchType=" + matchType + ", categoryId=" + categoryId + ", priority=" + priority + "]";
        }
    }
}
