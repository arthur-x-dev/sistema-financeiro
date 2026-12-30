package com.fintrack.integrations.application;

import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.application.port.in.FindConnection;
import com.fintrack.integrations.application.port.in.ListConnections;
import com.fintrack.integrations.application.port.in.ListProviders;
import com.fintrack.integrations.application.port.in.StartConnection;
import com.fintrack.integrations.application.port.out.ConnectionStore;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.BankConnectorException;
import com.fintrack.integrations.domain.port.ConnectionRequest;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ConsentExpiredException;
import com.fintrack.integrations.domain.port.ConsentRevokedException;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.ConsentStatus;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.ListConsents;
import com.github.f4b6a3.uuid.UuidCreator;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * As conexões bancárias. O começo tem duas transações, e o provedor é chamado entre elas, sem conexão de banco presa. Se
 * a segunda falha, a linha fica pendente e sem referência.
 */
public class ConnectionService implements StartConnection, ListConnections, FindConnection, ListProviders {

    private static final String ENTIDADE = "bank_connection";
    private static final String CRIADA = "BANK_CONNECTION_CREATED";
    private static final String MUDOU = "BANK_CONNECTION_STATUS_CHANGED";
    private static final String CONSENTIMENTO_RETIRADO = "CONSENT_WITHDRAWN";

    private final ConnectionStore connections;
    private final Optional<BankConnector> connector;
    private final Optional<CredentialCipher> cipher;
    private final ListConsents consents;
    private final FindActiveUser users;
    private final TrilhaDeAuditoria trail;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionOperations transaction;
    private final URI returnUrl;

    public ConnectionService(ConnectionStore connections, Optional<BankConnector> connector,
            Optional<CredentialCipher> cipher, ListConsents consents, FindActiveUser users, TrilhaDeAuditoria trail,
            Outbox outbox, Clock clock, TransactionOperations transaction, URI returnUrl) {
        this.connections = connections;
        this.connector = connector;
        this.cipher = cipher;
        this.consents = consents;
        this.users = users;
        this.trail = trail;
        this.outbox = outbox;
        this.clock = clock;
        this.transaction = transaction;
        this.returnUrl = returnUrl;
    }

    @Override
    public Result start(Command command) {
        if (connector.isEmpty() || cipher.isEmpty()) {
            throw new ServicoIndisponivelException(new IllegalStateException("agregador desligado"));
        }
        BankConnector provider = connector.get();
        ConnectionView pending = createPending(command, provider.provider().value());
        ConnectionStart start;
        try {
            start = provider.startConnection(
                    new ConnectionRequest(pending.id(), command.institutionId(), returnUrl));
        } catch (BankConnectorException e) {
            fail(command, pending, reasonOf(e));
            throw new ServicoIndisponivelException(e);
        }
        finish(command, pending, start, cipher.get());
        return new Result(pending, start.handoff());
    }

    @Override
    public Pagina<ConnectionView> list(UUID userId, ConnectionStatus status, PedidoDePagina page) {
        return connections.list(userId, status, page);
    }

    @Override
    public Optional<ConnectionView> find(UUID userId, UUID id) {
        return connections.find(userId, id);
    }

    @Override
    public List<ProviderId> providers() {
        return connector.map(BankConnector::provider).stream().toList();
    }

    private ConnectionView createPending(Command command, String provider) {
        Instant now = now();
        ConnectionView pending = new ConnectionView(UuidCreator.getTimeOrderedEpoch(now), command.institutionId(),
                provider, ConnectionStatus.PENDING, null, null, null, now);
        transaction.executeWithoutResult(t -> {
            if (!allowed(command.userId())) {
                throw new ConflitoException();
            }
            connections.insert(command.userId(), pending);
            record(command, pending, CRIADA, null, ConnectionStatus.PENDING, null);
        });
        return pending;
    }

    /** A segunda transação. A recusa sai depois do commit, para o que foi gravado ficar. */
    private void finish(Command command, ConnectionView pending, ConnectionStart start, CredentialCipher vault) {
        boolean kept = Boolean.TRUE.equals(transaction.execute(t -> {
            boolean allowed = allowed(command.userId());
            EncryptedCredential encrypted = start.credential() == null ? null
                    : vault.encrypt(pending.id(), start.credential());
            Instant now = now();
            if (!connections.saveStart(pending.id(), start.providerRef(), encrypted, now)) {
                return false;
            }
            // a credencial fica gravada para a revogação no provedor
            if (!allowed) {
                change(command, pending, ConnectionStatus.REVOKED, CONSENTIMENTO_RETIRADO, now);
            }
            return allowed;
        }));
        if (!kept) {
            throw new ConflitoException();
        }
    }

    private void fail(Command command, ConnectionView pending, String reason) {
        transaction.executeWithoutResult(t ->
                change(command, pending, ConnectionStatus.ERROR, reason, now()));
    }

    private void change(Command command, ConnectionView pending, ConnectionStatus to, String reason, Instant now) {
        if (connections.changeStatus(pending.id(), ConnectionStatus.PENDING, to, reason, now)) {
            record(command, pending, MUDOU, ConnectionStatus.PENDING, to, reason);
        }
    }

    /** Trilha e evento, na transação da mudança. */
    private void record(Command command, ConnectionView connection, String action, ConnectionStatus previous,
            ConnectionStatus status, String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (previous != null) {
            details.put("previousStatus", previous.name());
        }
        details.put("status", status.name());
        if (reason != null) {
            details.put("reason", reason);
        }
        details.put("provider", connection.provider());
        trail.registrar(new EventoDeAuditoria(command.userId(), action, ENTIDADE, connection.id(), command.ip(),
                details));
        outbox.append(new OutboxEvent("BankConnection", connection.id(), "BankConnectionStatusChanged",
                Map.of("connectionId", connection.id(), "userId", command.userId())));
    }

    private boolean allowed(UUID userId) {
        return users.findActive(userId).isPresent() && consents.list(userId).consents().stream()
                .anyMatch(c -> c.purpose() == ConsentPurpose.BANK_SHARING && c.status() == ConsentStatus.GRANTED);
    }

    /** Em microssegundos, como o banco guarda. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String reasonOf(BankConnectorException failure) {
        return switch (failure) {
            case ProviderUnavailableException e -> "PROVIDER_UNAVAILABLE";
            case InvalidPayloadException e -> "PROVIDER_INVALID_RESPONSE";
            case ConsentExpiredException e -> "PROVIDER_REJECTED";
            case ConsentRevokedException e -> "PROVIDER_REJECTED";
        };
    }
}
