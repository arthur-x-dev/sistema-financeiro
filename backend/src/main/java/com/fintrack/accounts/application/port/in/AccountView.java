package com.fintrack.accounts.application.port.in;

import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * A conta como quem a possui a vê. Os campos sem valor são nulos; os de cartão só existem em {@code CREDIT_CARD}, e
 * {@code bankConnectionId} só na conta vinda de uma conexão bancária.
 */
public record AccountView(UUID id, AccountType type, String name, UUID institutionId, String numberLast4,
        Money openingBalance, Money balance, Money creditLimit, Integer closingDay, Integer dueDay, Instant createdAt,
        long version, UUID bankConnectionId) {

    /** A conta manual, sem conexão. */
    public AccountView(UUID id, AccountType type, String name, UUID institutionId, String numberLast4,
            Money openingBalance, Money balance, Money creditLimit, Integer closingDay, Integer dueDay,
            Instant createdAt, long version) {
        this(id, type, name, institutionId, numberLast4, openingBalance, balance, creditLimit, closingDay, dueDay,
                createdAt, version, null);
    }

    @Override
    public String toString() {
        return "AccountView[id=" + id + "]";
    }
}
