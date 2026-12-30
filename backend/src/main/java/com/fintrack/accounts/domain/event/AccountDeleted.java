package com.fintrack.accounts.domain.event;

import java.util.UUID;

/**
 * Uma conta vai ser excluída. É síncrono, na mesma transação da exclusão: quem a usa recusa lançando, e a falha desfaz
 * tudo.
 */
public record AccountDeleted(UUID userId, UUID accountId) {
}
