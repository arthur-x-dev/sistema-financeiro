package com.fintrack.integrations.domain.port;

import com.fintrack.integrations.domain.ProviderId;
import java.time.Instant;

/** Confere a origem de um aviso do provedor, sobre os bytes como chegaram. */
public interface WebhookVerifier {

    ProviderId provider();

    /**
     * Confere a assinatura contra o instante {@code now} e traduz o aviso.
     *
     * @throws InvalidSignatureException quando a assinatura não vale
     */
    VerifiedWebhook verify(WebhookHeaders headers, byte[] rawBody, Instant now);
}
