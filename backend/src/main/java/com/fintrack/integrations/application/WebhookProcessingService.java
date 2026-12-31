package com.fintrack.integrations.application;

import com.fintrack.integrations.application.port.in.ProcessWebhook;
import com.fintrack.integrations.application.port.in.PurgeWebhookEvents;
import com.fintrack.integrations.application.port.out.LinkedConnections;
import com.fintrack.integrations.application.port.out.LinkedConnections.Linked;
import com.fintrack.integrations.application.port.out.WebhookStore;
import com.fintrack.integrations.application.port.out.WebhookStore.Pending;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.WebhookStatus;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.ConnectionState;
import com.fintrack.integrations.domain.port.ConsentExpiredException;
import com.fintrack.integrations.domain.port.ConsentRevokedException;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.messaging.PermanentMessageException;
import com.fintrack.shared.messaging.RetryDelays;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * O consumidor dos avisos. O aviso não traz dado: ou se pede a sincronização, ou se pergunta ao provedor o estado de
 * agora, fora de transação, e se grava só se a conexão não mudou desde a leitura.
 */
public class WebhookProcessingService implements ProcessWebhook, PurgeWebhookEvents {

    private static final Duration RETENCAO = Duration.ofDays(90);

    private final WebhookStore store;
    private final LinkedConnections connections;
    private final Optional<BankConnector> connector;
    private final Optional<CredentialCipher> cipher;
    private final TrilhaDeAuditoria trail;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionOperations transaction;

    public WebhookProcessingService(WebhookStore store, LinkedConnections connections,
            Optional<BankConnector> connector, Optional<CredentialCipher> cipher, TrilhaDeAuditoria trail,
            Outbox outbox, Clock clock, TransactionOperations transaction) {
        this.store = store;
        this.connections = connections;
        this.connector = connector;
        this.cipher = cipher;
        this.trail = trail;
        this.outbox = outbox;
        this.clock = clock;
        this.transaction = transaction;
    }

    @Override
    public void process(UUID webhookEventId) {
        // fora da transação do resto: a tentativa conta mesmo quando ela falha
        Optional<Pending> found = store.startAttempt(webhookEventId);
        if (found.isEmpty() || found.get().status() == WebhookStatus.PROCESSED
                || found.get().status() == WebhookStatus.IGNORED) {
            return;
        }
        Pending event = found.get();
        boolean last = event.attempts() >= RetryDelays.ATTEMPTS;
        Linked connection = null;
        try {
            connection = connections.findByRef(event.provider(), event.providerRef()).orElse(null);
            if (connection != null) {
                apply(webhookEventId, event, connection);
            } else if (last) {
                store.finish(webhookEventId, WebhookStatus.IGNORED, null);
            } else {
                // o aviso pode chegar antes do commit que grava a referência
                throw new IllegalStateException("conexao ainda desconhecida");
            }
        } catch (InvalidPayloadException e) {
            fail(webhookEventId, connection, WebhookStatus.FAILED, e);
            throw new PermanentMessageException("resposta invalida do provedor");
        } catch (RuntimeException e) {
            fail(webhookEventId, connection, last ? WebhookStatus.FAILED : WebhookStatus.PUBLISHED, e);
            throw e;
        }
    }

    @Override
    public int purge() {
        return store.deleteReceivedBefore(clock.instant().minus(RETENCAO));
    }

    private void apply(UUID id, Pending event, Linked connection) {
        if (connection.status() == ConnectionStatus.REVOKED) {
            conclude(id, connection, () -> { });
        } else if (event.type() == VerifiedWebhook.Type.TRANSACTIONS_AVAILABLE) {
            conclude(id, connection, () -> requestSync(connection));
        } else {
            ConnectionState state = ask(event, connection);
            conclude(id, connection, () -> change(event.provider(), connection, state));
        }
    }

    /**
     * O aviso é travado antes da conexão. O dono vem por último, pela chave estrangeira, e o expurgo da conta começa por
     * ele: se os dois se cruzarem, o banco desfaz um, e tanto a fila quanto o expurgo tentam de novo.
     */
    private void conclude(UUID id, Linked connection, Runnable effect) {
        transaction.executeWithoutResult(t -> {
            store.link(id, connection.id(), connection.userId());
            store.finish(id, WebhookStatus.PROCESSED, null);
            effect.run();
        });
    }

    private void fail(UUID id, Linked connection, WebhookStatus status, RuntimeException failure) {
        transaction.executeWithoutResult(t -> {
            if (connection != null) {
                store.link(id, connection.id(), connection.userId());
            }
            // só a classe: a mensagem pode trazer o que veio de fora
            store.finish(id, status, failure.getClass().getName());
        });
    }

    private ConnectionState ask(Pending event, Linked connection) {
        BankConnector provider = connector.filter(c -> c.provider().value().equals(event.provider()))
                .orElseThrow(() -> new IllegalStateException("o provedor do aviso nao esta ligado"));
        ConnectionCredential credential = connection.credential() == null ? null : cipher
                .orElseThrow(() -> new IllegalStateException("sem cofre para abrir a credencial"))
                .decrypt(connection.id(), connection.credential());
        try {
            return provider.fetchStatus(new ConnectionAccess(event.providerRef(), credential));
        } catch (ConsentExpiredException e) {
            return new ConnectionState(ConnectionStatus.EXPIRED, null);
        } catch (ConsentRevokedException e) {
            return new ConnectionState(ConnectionStatus.REVOKED, null);
        }
    }

    private void change(String provider, Linked connection, ConnectionState state) {
        ConnectionStatus from = connection.status();
        ConnectionStatus to = from;
        String reason = null;
        switch (state.status()) {
            case ACTIVE -> to = ConnectionStatus.ACTIVE;
            case EXPIRED -> {
                // o diagrama não leva uma pendente a vencida
                to = from == ConnectionStatus.PENDING ? ConnectionStatus.ERROR : ConnectionStatus.EXPIRED;
                reason = "CONSENT_EXPIRED";
            }
            case REVOKED -> {
                to = ConnectionStatus.REVOKED;
                reason = "PROVIDER_REVOKED";
            }
            // o aviso não traz o motivo: quem decide ERROR é a sincronização
            case PENDING, ERROR -> {
            }
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!from.changesTo(to)) {
            // o consentimento pode ser renovado sem a conexão mudar de estado: só o prazo, sem trilha nem evento
            if (state.status() == from && state.consentExpiresAt() != null) {
                connections.update(connection.id(), from, from, null, state.consentExpiresAt(), now);
            }
            return;
        }
        if (!connections.update(connection.id(), from, to, reason, state.consentExpiresAt(), now)) {
            throw new IllegalStateException("a conexao mudou durante a consulta");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("previousStatus", from.name());
        details.put("status", to.name());
        if (reason != null) {
            details.put("reason", reason);
        }
        details.put("provider", provider);
        trail.registrar(new EventoDeAuditoria(connection.userId(), "BANK_CONNECTION_STATUS_CHANGED",
                "bank_connection", connection.id(), null, details));
        outbox.append(event(connection, "BankConnectionStatusChanged"));
        if (to == ConnectionStatus.ACTIVE) {
            requestSync(connection);
        }
    }

    private void requestSync(Linked connection) {
        outbox.append(event(connection, "integrations.sync-requested"));
    }

    private static OutboxEvent event(Linked connection, String type) {
        return new OutboxEvent("BankConnection", connection.id(), type,
                Map.of("connectionId", connection.id(), "userId", connection.userId()));
    }
}
