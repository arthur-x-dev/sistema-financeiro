package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A transação como quem a possui a vê. {@code merchantName}, {@code categoryId} e {@code notes} são nulos sem valor;
 * {@code tags} é vazia sem tag e vem na ordem do banco, sem olhar a caixa. {@code transferGroupId} é nulo fora de
 * transferência, e igual nas duas pernas de uma. {@code installment} é nulo fora de parcela, e {@code occurrence}, fora de
 * ocorrência de recorrência.
 */
public record Transaction(UUID id, UUID accountId, Money amount, Direction direction, Status status,
        Instant bookedAt, String description, String merchantName, UUID categoryId, CategorySource categorySource,
        Origin origin, String notes, boolean international, Instant createdAt, long version, List<String> tags,
        UUID transferGroupId, Installment installment, Occurrence occurrence) {

    /** A parcela {@code number} de {@code total} do grupo. */
    public record Installment(UUID groupId, int number, int total) {
    }

    /** A ocorrência do dia {@code date} da recorrência. */
    public record Occurrence(UUID recurrenceId, LocalDate date) {
    }

    public enum Status { PENDING, POSTED }

    public enum CategorySource { RULE, LEARNED, USER, NONE }

    public enum Origin { MANUAL, OFX, CSV, AGGREGATOR }

    public Transaction {
        tags = List.copyOf(tags);
    }

    public Transaction withTags(List<String> novas) {
        return new Transaction(id, accountId, amount, direction, status, bookedAt, description, merchantName,
                categoryId, categorySource, origin, notes, international, createdAt, version, novas,
                transferGroupId, installment, occurrence);
    }

    public Transaction withStatus(Status novo) {
        return new Transaction(id, accountId, amount, direction, novo, bookedAt, description, merchantName,
                categoryId, categorySource, origin, notes, international, createdAt, version, tags,
                transferGroupId, installment, occurrence);
    }

    /** Sem o valor e sem os textos da pessoa. */
    @Override
    public String toString() {
        return "Transaction[id=" + id + ", accountId=" + accountId + ", direction=" + direction + ", status="
                + status + ", version=" + version + "]";
    }
}
