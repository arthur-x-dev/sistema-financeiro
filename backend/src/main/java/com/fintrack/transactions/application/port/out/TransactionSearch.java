package com.fintrack.transactions.application.port.out;

import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.domain.Direction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A busca nas transações gravadas: sempre só as vivas do dono. */
public interface TransactionSearch {

    /** A página pedida, na ordem do campo e da direção, com o desempate crescente pelo id. */
    List<Transaction> find(UUID userId, Filter filter, PedidoDePagina page);

    /** Quantas o mesmo filtro acha, sem paginar. */
    long count(UUID userId, Filter filter);

    /**
     * Filtro nulo não filtra. {@code from} é inclusivo e {@code before} é exclusivo. O texto, a tag e os valores ficam fora do
     * {@code toString()}.
     */
    record Filter(Instant from, Instant before, UUID accountId, UUID categoryId, BigDecimal minAmount,
            BigDecimal maxAmount, String text, Transaction.Status status, Direction direction,
            String tag) {

        @Override
        public String toString() {
            return "Filter[accountId=" + accountId + ", categoryId=" + categoryId + ", status=" + status
                    + ", direction=" + direction + "]";
        }
    }
}
