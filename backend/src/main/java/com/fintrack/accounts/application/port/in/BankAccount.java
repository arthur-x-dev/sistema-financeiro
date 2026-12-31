package com.fintrack.accounts.application.port.in;

import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;

/** Uma conta como o banco a informa. {@code numberLast4} e {@code balance} podem ser nulos. */
public record BankAccount(String externalId, AccountType type, String name, String numberLast4, CurrencyCode currency,
        Money balance) {

    @Override
    public String toString() {
        return "BankAccount[type=" + type + "]";
    }
}
