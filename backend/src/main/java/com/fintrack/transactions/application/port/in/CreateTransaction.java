package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lança uma transação manual, ou as parcelas de uma, numa só transação de banco. A de data até hoje, no fuso da pessoa,
 * nasce efetivada e move o saldo da conta; a de depois nasce pendente, fora do saldo. Com {@code installments}, o valor é
 * o total, há uma parcela por mês a partir da data enviada e a resposta é a primeira.
 *
 * <p>Recusa no campo, com {@code CampoInvalidoException}, a conta e a categoria que a pessoa não vê, o valor que não é
 * positivo, está em outra moeda ou não dá a menor unidade a cada parcela, a data fora do intervalo de 1900 a cinco anos
 * depois de hoje e a categoria que não combina com o sentido.
 *
 * <p>Com {@code occurrence}, é o lançamento de uma recorrência: a trilha não tem ator.
 */
public interface CreateTransaction {

    Transaction create(Command command);

    record Command(UUID userId, UUID accountId, Money amount, Direction direction, Instant bookedAt,
            String description, String merchantName, UUID categoryId, String notes, boolean international,
            List<String> tags, Integer installments,
            Transaction.Occurrence occurrence, String ip) {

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
