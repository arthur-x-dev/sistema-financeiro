package com.fintrack.categories.application.port.in;

import java.util.UUID;

public interface RenameCategory {

    Category rename(Command command);

    record Command(UUID userId, UUID id, long version, String name, String ip) {

        /** Sem o nome e sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", id=" + id + ", version=" + version + "]";
        }
    }
}
