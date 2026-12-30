package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * Transfere entre duas contas da pessoa: um débito na origem e um crédito no destino, gravados e movidos na mesma
 * transação de banco.
 *
 * <p>Recusa no campo, com {@code CampoInvalidoException}, a conta que a pessoa não vê, o destino igual à origem ou em
 * outra moeda, o valor que não é positivo ou não está na moeda da origem e a data depois de hoje.
 */
public interface CreateTransfer {

    Transfer transfer(Command command);

    record Command(UUID userId, UUID fromAccountId, UUID toAccountId, Money amount, Instant bookedAt,
            String description, String ip) {

        /** Sem o valor e sem os textos da pessoa. */
        @Override
        public String toString() {
            return "CreateTransfer.Command[userId=" + userId + ", fromAccountId=" + fromAccountId + ", toAccountId="
                    + toAccountId + "]";
        }
    }
}
