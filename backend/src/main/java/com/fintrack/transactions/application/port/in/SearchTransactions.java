package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.domain.Direction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** A página das transações vivas da pessoa, filtrada, ordenada e contada com os mesmos filtros. */
public interface SearchTransactions {

    Pagina<Transaction> search(Query query);

    /**
     * Filtro nulo não filtra; {@code page} vem com o campo e a direção já preenchidos. {@code from} e {@code to} são dias
     * inclusivos no fuso do perfil. O texto buscado, a tag e os valores são dado da pessoa e ficam fora do {@code toString()}.
     */
    record Query(UUID userId, PedidoDePagina page, LocalDate from, LocalDate to, UUID accountId, UUID categoryId,
            BigDecimal minAmount, BigDecimal maxAmount, String text, Transaction.Status status, Direction direction, String tag) {

        @Override
        public String toString() {
            return "Query[userId=" + userId + "]";
        }
    }
}
