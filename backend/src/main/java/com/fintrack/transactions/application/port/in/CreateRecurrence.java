package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Cadastra uma recorrência, sem lançar nada: quem cria as transações é o job, no dia de cada uma.
 *
 * <p>Recusa no campo, com {@code CampoInvalidoException}, o que o lançamento recusaria na conta, no valor e na categoria,
 * a primeira data fora do intervalo de hoje a cinco anos, no fuso da pessoa, e o fim antes dela.
 */
public interface CreateRecurrence {

    Recurrence create(Command command);

    record Command(UUID userId, UUID accountId, Money amount, Direction direction, String description,
            String merchantName, UUID categoryId, Frequency frequency, LocalDate startDate, LocalDate endDate,
            String ip) {

        /** Sem o valor e sem os textos da pessoa. */
        @Override
        public String toString() {
            return "CreateRecurrence.Command[userId=" + userId + ", accountId=" + accountId + "]";
        }
    }
}
