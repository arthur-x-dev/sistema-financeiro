package com.fintrack.integrations.application;

import com.fintrack.integrations.application.port.in.ReceiveWebhook;
import com.fintrack.integrations.application.port.out.WebhookStore;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidSignatureException;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.github.f4b6a3.uuid.UuidCreator;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.dao.UncategorizedDataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;

/** Confere a origem, grava o aviso com o pedido de processamento e conta o que recusa. */
public class WebhookReceptionService implements ReceiveWebhook {

    private static final String RECUSAS = "fintrack.webhook.recusas";

    private final Optional<WebhookVerifier> verifier;
    private final WebhookStore store;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionOperations transaction;
    private final MeterRegistry meters;

    public WebhookReceptionService(Optional<WebhookVerifier> verifier, WebhookStore store, Outbox outbox, Clock clock,
            TransactionOperations transaction, MeterRegistry meters) {
        this.verifier = verifier;
        this.store = store;
        this.outbox = outbox;
        this.clock = clock;
        this.transaction = transaction;
        this.meters = meters;
    }

    @Override
    public boolean accepts(String provider) {
        return verifier.map(v -> v.provider().value().equals(provider)).orElse(false);
    }

    @Override
    public Receipt receive(String provider, WebhookHeaders headers, byte[] rawBody) {
        WebhookVerifier check = verifier.filter(v -> accepts(provider))
                .orElseThrow(RecursoNaoEncontradoException::new);
        // o rótulo vem do verificador, nunca da URL
        String name = check.provider().value();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        VerifiedWebhook event = verify(check, name, headers, rawBody, now);
        try {
            return transaction.execute(t -> save(name, event, now));
        } catch (DataAccessResourceFailureException | TransientDataAccessException | UncategorizedDataAccessException
                | TransactionException e) {
            // a não classificada: se a conexão cai no meio, a falha do rollback toma o lugar da falha da gravação
            throw new ServicoIndisponivelException(e);
        }
    }

    private VerifiedWebhook verify(WebhookVerifier check, String provider, WebhookHeaders headers, byte[] rawBody,
            Instant now) {
        try {
            return check.verify(headers, rawBody, now);
        } catch (InvalidSignatureException e) {
            count(provider, switch (e.reason()) {
                case HEADER -> "cabecalho";
                case SIGNATURE -> "assinatura";
                case WINDOW -> "janela";
            });
            throw e;
        } catch (InvalidPayloadException e) {
            count(provider, "corpo");
            throw e;
        }
    }

    private void count(String provider, String reason) {
        meters.counter(RECUSAS, "provider", provider, "motivo", reason).increment();
    }

    private Receipt save(String provider, VerifiedWebhook event, Instant now) {
        UUID id = UuidCreator.getTimeOrderedEpoch(now);
        if (!store.insert(id, provider, event, now)) {
            return Receipt.DUPLICATE;
        }
        outbox.append(new OutboxEvent("WebhookEvent", id, "integrations.webhook-received",
                Map.of("webhookEventId", id)));
        return Receipt.ACCEPTED;
    }
}
