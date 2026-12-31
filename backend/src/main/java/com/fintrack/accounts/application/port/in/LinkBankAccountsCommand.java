package com.fintrack.accounts.application.port.in;

import java.util.List;
import java.util.UUID;

/** As contas de uma conexão da pessoa. Quem chama garante que a conexão é dela. {@code institutionId} pode ser nulo. */
public record LinkBankAccountsCommand(UUID userId, UUID connectionId, UUID institutionId, List<BankAccount> accounts) {

    public LinkBankAccountsCommand {
        accounts = List.copyOf(accounts);
    }

    @Override
    public String toString() {
        return "LinkBankAccountsCommand[userId=" + userId + ", connectionId=" + connectionId + "]";
    }
}
