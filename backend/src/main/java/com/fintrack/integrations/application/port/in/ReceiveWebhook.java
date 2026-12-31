package com.fintrack.integrations.application.port.in;

import com.fintrack.integrations.domain.port.WebhookHeaders;

/** Recebe um aviso do provedor e o guarda uma vez só. */
public interface ReceiveWebhook {

    enum Receipt {
        ACCEPTED,
        DUPLICATE
    }

    /** Se o provedor é o que está ligado. */
    boolean accepts(String provider);

    /**
     * @throws com.fintrack.integrations.domain.port.InvalidSignatureException quando a origem não se prova
     * @throws com.fintrack.integrations.domain.port.InvalidPayloadException quando o corpo assinado é ilegível
     * @throws com.fintrack.shared.problem.ServicoIndisponivelException com o banco fora, e nada foi recebido
     */
    Receipt receive(String provider, WebhookHeaders headers, byte[] rawBody);
}
