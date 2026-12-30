package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Edita uma transação na versão esperada, desfazendo no saldo o efeito antigo e aplicando o novo.
 *
 * <p>Como {@link CreateTransaction}, e ainda {@code RecursoNaoEncontradoException} para a que a pessoa não vê e
 * {@code ConflitoException} para a versão que ficou para trás.
 */
public interface UpdateTransaction {

    Transaction update(Command command);

    /**
     * Um campo nulo fica como está; {@code cleared} traz os opcionais que a pessoa mandou limpar. Em {@code tags}, a
     * lista substitui a inteira, e a vazia limpa.
     */
    record Command(UUID userId, UUID id, long expectedVersion, UUID accountId, Money amount, Direction direction,
            Instant bookedAt, String description, String merchantName, UUID categoryId, String notes,
            Boolean international, Set<String> cleared, List<String> tags, String ip) {

        public Command {
            cleared = Set.copyOf(cleared);
            tags = tags == null ? null : List.copyOf(tags);
        }

        /** Sem o valor e sem os textos da pessoa. */
        @Override
        public String toString() {
            return "UpdateTransaction.Command[userId=" + userId + ", id=" + id + "]";
        }
    }
}
