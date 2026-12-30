package com.fintrack.accounts.application.port.in;

import com.fintrack.shared.money.Money;
import java.util.Set;
import java.util.UUID;

/** Campo nulo é ausente e fica como está; o {@code null} explícito de um opcional vai pelo nome em {@code cleared}. */
public record UpdateAccountCommand(UUID userId, UUID id, long expectedVersion, String name, Money openingBalance,
        UUID institutionId, String numberLast4, Money creditLimit, Integer closingDay, Integer dueDay,
        Set<String> cleared, String ip) {

    public UpdateAccountCommand {
        cleared = Set.copyOf(cleared);
    }

    @Override
    public Set<String> cleared() {
        return Set.copyOf(cleared);
    }

    /** Sem nome, número, valores nem IP: o comando pode parar num log. */
    @Override
    public String toString() {
        return "UpdateAccountCommand[userId=" + userId + ", id=" + id + "]";
    }
}
