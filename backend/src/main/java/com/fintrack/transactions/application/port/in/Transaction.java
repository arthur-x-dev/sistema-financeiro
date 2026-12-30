package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.UUID;

/** A transação como quem a possui a vê. {@code merchantName}, {@code categoryId} e {@code notes} são nulos sem valor. */
public record Transaction(UUID id, UUID accountId, Money amount, Direction direction, Status status,
        Instant bookedAt, String description, String merchantName, UUID categoryId, CategorySource categorySource,
        Origin origin, String notes, boolean international, Instant createdAt, long version) {

    public enum Status { PENDING, POSTED }

    public enum CategorySource { RULE, LEARNED, USER, NONE }

    public enum Origin { MANUAL, OFX, CSV, AGGREGATOR }

    /** Sem o valor e sem os textos da pessoa. */
    @Override
    public String toString() {
        return "Transaction[id=" + id + ", accountId=" + accountId + ", direction=" + direction + ", status="
                + status + ", version=" + version + "]";
    }
}
