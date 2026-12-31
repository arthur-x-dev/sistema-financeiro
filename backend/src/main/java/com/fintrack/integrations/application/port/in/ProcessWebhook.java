package com.fintrack.integrations.application.port.in;

import java.util.UUID;

/** Leva um aviso guardado até a conexão. Aceita a mesma entrega mais de uma vez. */
public interface ProcessWebhook {

    void process(UUID webhookEventId);
}
