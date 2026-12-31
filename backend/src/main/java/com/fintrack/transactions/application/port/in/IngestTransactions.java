package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Para os outros módulos: grava as transações que vêm de fora, cada uma uma vez só. Entra na transação de banco de quem
 * chama, ou abre uma.
 */
public interface IngestTransactions {

    int MAXIMO_DE_ITENS = 500;

    /**
     * Grava o lote: cria o que é novo, atualiza o que o provedor mudou e recusa só o item que não serve.
     *
     * @throws com.fintrack.shared.problem.ConflitoException se uma conta sumiu no meio; nada do lote fica
     */
    Report ingest(Batch batch);

    /** Retira as pendentes da conexão que o provedor deixou de mandar, e diz quantas. */
    int withdraw(Window window);

    enum Direction { DEBIT, CREDIT }

    /** Até 500 itens: do agregador, com a conexão; de arquivo ({@code OFX} e {@code CSV}), sem ela. */
    record Batch(UUID userId, UUID connectionId, Transaction.Origin origin, List<Item> items) {

        public Batch {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(origin, "origin");
            items = List.copyOf(items);
            if (items.size() > MAXIMO_DE_ITENS) {
                throw new IllegalArgumentException("lote grande demais");
            }
            if (origin == Transaction.Origin.MANUAL
                    || (origin == Transaction.Origin.AGGREGATOR) != (connectionId != null)) {
                throw new IllegalArgumentException("origem e conexao nao combinam");
            }
        }

        /** Sem os itens. */
        @Override
        public String toString() {
            return "Batch[userId=" + userId + ", connectionId=" + connectionId + ", origin=" + origin + ", items="
                    + items.size() + "]";
        }
    }

    /** A transação como a origem a diz; {@code merchantName} pode ser nulo. */
    record Item(String externalId, UUID accountId, Money amount, Direction direction, Transaction.Status status,
            Instant bookedAt, String description, String merchantName) {

        /** Sem o valor, o id externo e os textos. */
        @Override
        public String toString() {
            return "Item[accountId=" + accountId + ", direction=" + direction + ", status=" + status + "]";
        }
    }

    /** {@code suspected} está dentro de {@code created}. */
    record Report(int created, int updated, int unchanged, int suspected, int refused) {
    }

    /** O que o provedor mandou, por inteiro, das transações de {@code since} em diante. */
    record Window(UUID userId, UUID connectionId, Instant since, Set<String> seen) {

        public Window {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(connectionId, "connectionId");
            Objects.requireNonNull(since, "since");
            seen = Set.copyOf(seen);
        }

        /** Sem os ids externos. */
        @Override
        public String toString() {
            return "Window[userId=" + userId + ", connectionId=" + connectionId + ", since=" + since + "]";
        }
    }
}
