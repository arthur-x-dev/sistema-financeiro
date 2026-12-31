package com.fintrack.integrations.infrastructure.webhook;

import com.fintrack.integrations.application.port.in.ProcessWebhook;
import com.fintrack.shared.messaging.PermanentMessageException;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** A fila {@code integrations.webhook-received}: retry, DLQ e correlação são da fábrica padrão. */
class ConsumidorDeWebhooks {

    private final ProcessWebhook processamento;
    private final JsonMapper json;

    ConsumidorDeWebhooks(ProcessWebhook processamento, JsonMapper json) {
        this.processamento = processamento;
        this.json = json;
    }

    @RabbitListener(queues = "integrations.webhook-received")
    void aoReceber(Message mensagem) {
        processamento.process(aviso(mensagem.getBody()));
    }

    private UUID aviso(byte[] corpo) {
        try {
            return UUID.fromString(json.readTree(corpo).path("data").path("webhookEventId").asString());
        } catch (JacksonException | IllegalArgumentException e) {
            // sem a causa: o texto dela cita o corpo
            throw new PermanentMessageException("mensagem ilegivel");
        }
    }
}
