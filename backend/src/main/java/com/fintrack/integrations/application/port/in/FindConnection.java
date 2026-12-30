package com.fintrack.integrations.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Uma conexão da própria pessoa; a de outra é vazio. */
public interface FindConnection {

    Optional<ConnectionView> find(UUID userId, UUID id);
}
