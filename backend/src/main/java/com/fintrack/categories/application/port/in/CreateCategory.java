package com.fintrack.categories.application.port.in;

import java.util.UUID;

public interface CreateCategory {

    Category create(Command command);

    /** {@code parentId} nulo é categoria raiz. */
    record Command(UUID userId, String name, Category.Kind kind, UUID parentId, String ip) {

        /** Sem o nome e sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", kind=" + kind + ", parentId=" + parentId + "]";
        }
    }
}
