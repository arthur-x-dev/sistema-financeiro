package com.fintrack.categories.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Para os outros módulos: a categoria viva, do sistema ou da própria pessoa; de outra pessoa, vazio. */
public interface FindCategory {

    Optional<Category> find(UUID user, UUID id);
}
