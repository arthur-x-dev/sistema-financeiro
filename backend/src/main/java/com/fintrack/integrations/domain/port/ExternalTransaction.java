package com.fintrack.integrations.domain.port;

import com.fintrack.shared.money.Money;
import java.time.Instant;

/** Transação no modelo único: valor sempre positivo, com o sentido em {@code direction}. */
public record ExternalTransaction(String externalId, String externalAccountId, Money amount, Direction direction,
        Status status, Instant bookedAt, String description, String merchantName) {

    public enum Direction {
        DEBIT,
        CREDIT
    }

    public enum Status {
        PENDING,
        POSTED
    }

    public ExternalTransaction {
        if (amount.amount().signum() <= 0) {
            throw new IllegalArgumentException("transacao sem valor positivo");
        }
    }

    /** Sem valor, descrição nem estabelecimento: são dado da pessoa. */
    @Override
    public String toString() {
        return "ExternalTransaction[externalId=" + externalId + ", externalAccountId=" + externalAccountId
                + ", status=" + status + ", currency=" + amount.currency() + "]";
    }
}
