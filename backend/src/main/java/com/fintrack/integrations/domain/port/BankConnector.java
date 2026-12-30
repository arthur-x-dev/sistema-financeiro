package com.fintrack.integrations.domain.port;

import com.fintrack.integrations.domain.ProviderId;
import java.time.Instant;
import java.util.List;

/**
 * O agregador bancário visto de dentro (Fase 3, seção 3.1). As operações só lançam
 * {@link BankConnectorException}.
 */
public interface BankConnector {

    ProviderId provider();

    ConnectionStart startConnection(ConnectionRequest request);

    ConnectionState fetchStatus(ConnectionAccess connection);

    List<ExternalAccount> fetchAccounts(ConnectionAccess connection);

    TransactionPage fetchTransactions(ConnectionAccess connection, Instant since, Cursor cursor);

    /** Conexão já revogada no provedor é sucesso. */
    void revoke(ConnectionAccess connection);
}
