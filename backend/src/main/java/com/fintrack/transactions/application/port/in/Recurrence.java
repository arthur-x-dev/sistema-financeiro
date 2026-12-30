package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Schedule;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A recorrência como quem a possui a vê. {@code merchantName}, {@code categoryId} e {@code endDate} são nulos sem valor.
 * {@code nextDate} é a próxima ocorrência por criar; quando passa do {@code endDate}, que é inclusivo, ela está encerrada.
 */
public record Recurrence(UUID id, UUID accountId, Money amount, Direction direction, String description,
        String merchantName, UUID categoryId, Schedule schedule, LocalDate nextDate, LocalDate endDate,
        Instant createdAt, long version) {

    /** Passou do fim: não há mais o que criar. */
    public boolean ended() {
        return endDate != null && nextDate.isAfter(endDate);
    }

    /** Sem o valor e sem os textos da pessoa. */
    @Override
    public String toString() {
        return "Recurrence[id=" + id + ", accountId=" + accountId + ", direction=" + direction + ", version="
                + version + "]";
    }
}
