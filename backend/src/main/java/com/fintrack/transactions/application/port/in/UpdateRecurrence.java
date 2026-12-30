package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Edita uma recorrência sem mudar o que ela já lançou. A próxima data fica como está, salvo na encerrada que volta a
 * valer, que avança até a primeira data de hoje em diante; a frequência diferente passa a contar a partir dela.
 */
public interface UpdateRecurrence {

    Recurrence update(Command command);

    /** Campo nulo fica como está; {@code cleared} traz os opcionais a limpar. */
    record Command(UUID userId, UUID id, long expectedVersion, UUID accountId, Money amount, Direction direction,
            String description, String merchantName, UUID categoryId, Frequency frequency, LocalDate endDate,
            Set<String> cleared, String ip) {

        public Command {
            cleared = Set.copyOf(cleared);
        }

        /** Sem o valor e sem os textos da pessoa. */
        @Override
        public String toString() {
            return "UpdateRecurrence.Command[userId=" + userId + ", id=" + id + "]";
        }
    }
}
