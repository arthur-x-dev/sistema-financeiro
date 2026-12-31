package com.fintrack.transactions.application.port.out;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * As transações vistas por quem importa: com o id externo e também as excluídas. Tudo é filtrado pelo dono. A chave de
 * uma importada é {@code (conexão, id externo)} e, sem conexão, {@code (conta, id externo)}.
 */
public interface IngestionStore {

    record Key(UUID accountId, String externalId) {

        /** Sem o id externo. */
        @Override
        public String toString() {
            return "Key[accountId=" + accountId + "]";
        }
    }

    /** A linha como está; {@code withdrawn} é a retirada pelo provedor, que também é {@code deleted}. */
    record Stored(Transaction transaction, UUID connectionId, String externalId, boolean deleted, boolean withdrawn) {

        /** Sem o id externo. */
        @Override
        public String toString() {
            return "Stored[transaction=" + transaction + ", deleted=" + deleted + ", withdrawn=" + withdrawn + "]";
        }
    }

    /** {@code suspected}: a linha já está numa suspeita de repetição, de um lado ou do outro. */
    record Candidate(Stored stored, boolean suspected) {
    }

    /**
     * As linhas das chaves, excluídas também, travadas na ordem de id até o fim da transação. A trava não é a da chave,
     * e não espera quem insere filha na linha. Com conexão, a conta da chave não entra na busca.
     */
    List<Stored> lock(UUID userId, UUID connectionId, List<Key> keys);

    /** {@code false} se a chave já existe, e então nada foi gravado. {@code duplicateOfId} pode ser nulo. */
    boolean insert(UUID userId, Stored added, UUID duplicateOfId);

    /** As da conta com este valor e sentido e data em {@code [from, until)}, excluídas também, sem trava. */
    List<Candidate> candidates(UUID userId, UUID accountId, Instant from, Instant until, Money amount,
            Direction direction);

    /**
     * Grava o que a origem pode mudar, a chave e as marcas de exclusão, se a versão ainda é a esperada, e sobe a versão.
     */
    boolean update(UUID userId, Stored changed, long expectedVersion, Instant now);

    /**
     * Retira as pendentes vivas da conexão com data de {@code since} em diante e id externo fora de {@code seen}, e
     * devolve os ids delas.
     */
    List<UUID> withdraw(UUID userId, UUID connectionId, Instant since, Set<String> seen, Instant now);
}
