package com.fintrack.categories.domain.event;

import java.util.UUID;

/** Publicado na transação da exclusão: quem guarda a categoria a solta junto (D9 da Fase 2). */
public record CategoryDeleted(UUID userId, UUID categoryId) {
}
