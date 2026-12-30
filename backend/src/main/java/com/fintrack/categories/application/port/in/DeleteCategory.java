package com.fintrack.categories.application.port.in;

import java.util.UUID;

/** Exclusão lógica, recusada enquanto houver subcategoria viva. */
public interface DeleteCategory {

    void delete(Command command);

    record Command(UUID userId, UUID id, String ip) {
    }
}
