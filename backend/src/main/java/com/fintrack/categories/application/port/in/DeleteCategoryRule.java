package com.fintrack.categories.application.port.in;

import java.util.UUID;

/** Exclusão lógica; libera a condição para uma regra nova. */
public interface DeleteCategoryRule {

    void delete(Command command);

    record Command(UUID userId, UUID id, String ip) {
    }
}
