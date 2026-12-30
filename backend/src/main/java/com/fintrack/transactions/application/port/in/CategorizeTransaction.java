package com.fintrack.transactions.application.port.in;

import java.util.UUID;

/**
 * Corrige a categoria de uma transação na versão esperada e ensina a escolha às regras da pessoa. O saldo não se move.
 *
 * <p>{@code RecursoNaoEncontradoException} para a transação que a pessoa não vê, {@code ConflitoException} para a versão
 * que ficou para trás e {@code CampoInvalidoException} em {@code categoryId} para a categoria que ela não vê ou que não
 * combina com o sentido.
 */
public interface CategorizeTransaction {

    Transaction categorize(Command command);

    record Command(UUID userId, UUID id, long expectedVersion, UUID categoryId, String ip) {

        /** Sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", id=" + id + ", categoryId=" + categoryId + "]";
        }
    }
}
