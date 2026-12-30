package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lança uma transação manual e efetivada, movendo o saldo da conta na mesma transação de banco.
 *
 * <p>Recusa no campo, com {@code CampoInvalidoException}, a conta e a categoria que a pessoa não vê, o valor que não é
 * positivo ou está em outra moeda, a data depois de hoje e a categoria que não combina com o sentido.
 */
public interface CreateTransaction {

    Transaction create(Command command);

    record Command(UUID userId, UUID accountId, Money amount, Direction direction, Instant bookedAt,
            String description, String merchantName, UUID categoryId, String notes, boolean international,
            List<String> tags, String ip) {

        public Command {
            tags = List.copyOf(tags);
        }

        /** Sem o valor e sem os textos da pessoa. */
        @Override
        public String toString() {
            return "CreateTransaction.Command[userId=" + userId + ", accountId=" + accountId + "]";
        }
    }
}
