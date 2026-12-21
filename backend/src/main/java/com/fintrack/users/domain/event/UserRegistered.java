package com.fintrack.users.domain.event;

import java.time.Instant;
import java.util.UUID;

/** Um usuário se cadastrou. Sem dado pessoal: só quem e quando. Publicado depois do commit. */
public record UserRegistered(UUID userId, Instant occurredAt) {
}
