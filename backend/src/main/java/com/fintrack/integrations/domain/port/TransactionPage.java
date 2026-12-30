package com.fintrack.integrations.domain.port;

import java.util.List;

/**
 * Uma página de transações. {@code next} é nulo na última; {@code skipped} conta os itens inválidos que o adaptador
 * pulou.
 */
public record TransactionPage(List<ExternalTransaction> items, Cursor next, int skipped) {

    public TransactionPage {
        items = List.copyOf(items);
        if (skipped < 0) {
            throw new IllegalArgumentException("contagem de itens pulados negativa");
        }
    }
}
