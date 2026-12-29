package com.fintrack.users.application.port.in;

/**
 * Põe a conta em exclusão pendente. Entra na transação de quem chama, que encerra as sessões nela. Recusa o último
 * {@code ADMIN} com outros usuários, a conta que não está ativa e a senha que mudou depois de conferida; a recusa desfaz a
 * transação inteira.
 */
public interface RequestAccountDeletion {

    void request(RequestAccountDeletionCommand comando);
}
