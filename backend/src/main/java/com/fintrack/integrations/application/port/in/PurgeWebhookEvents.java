package com.fintrack.integrations.application.port.in;

/** A retenção dos avisos recebidos. */
public interface PurgeWebhookEvents {

    /** @return quantos avisos foram apagados */
    int purge();
}
