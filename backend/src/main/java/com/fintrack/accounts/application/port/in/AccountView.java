package com.fintrack.accounts.application.port.in;

import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.Money;
import java.time.Instant;
import java.util.UUID;

/** A conta como quem a possui a vê. Os campos sem valor são nulos; os de cartão só existem em {@code CREDIT_CARD}. */
public record AccountView(UUID id, AccountType type, String name, UUID institutionId, String numberLast4,
        Money openingBalance, Money balance, Money creditLimit, Integer closingDay, Integer dueDay, Instant createdAt,
        long version) {
}
