package com.fintrack.users.domain.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Um usuário revogou um consentimento. Sem dado pessoal: só quem, qual e quando. Publicado depois do commit e em memória: se o
 * processo cair no meio, perde-se. Trocar a versão da política não é revogar.
 */
public record ConsentRevoked(UUID userId, String purpose, Instant occurredAt) {
}
