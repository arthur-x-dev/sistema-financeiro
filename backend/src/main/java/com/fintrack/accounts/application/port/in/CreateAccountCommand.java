package com.fintrack.accounts.application.port.in;

import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.Money;
import java.util.UUID;

/** Os opcionais vêm nulos quando ausentes. */
public record CreateAccountCommand(UUID userId, AccountType type, String name, Money openingBalance, UUID institutionId,
        String numberLast4, Money creditLimit, Integer closingDay, Integer dueDay, String ip) {

    /** Sem nome, número, valores nem IP: o comando pode parar num log. */
    @Override
    public String toString() {
        return "CreateAccountCommand[userId=" + userId + ", type=" + type + "]";
    }
}
