package com.fintrack.shared.outbox;

import com.fintrack.shared.messaging.MessagingConfig;
import com.fintrack.shared.web.CorrelationIdFilter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpResourceNotAvailableException;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O publicador AMQP: confirmação do broker por mensagem, e {@code mandatory} nos comandos. */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
class PublicadorAmqpConfig {

    @Bean
    MessagePublisher messagePublisher(ConnectionFactory conexoes, JsonMapper json) {
        // Os templates não são beans: o RabbitTemplate do Boot segue como está.
        return new PublicadorAmqp(template(conexoes, true), template(conexoes, false), json);
    }

    private static RabbitTemplate template(ConnectionFactory conexoes, boolean mandatory) {
        RabbitTemplate template = new RabbitTemplate(conexoes);
        template.setMandatory(mandatory);
        // A devolução é lida no CorrelationData; sem este retorno, a biblioteca avisa no log por conta própria.
        template.setReturnsCallback(devolvida -> { });
        return template;
    }

    private static final class PublicadorAmqp implements MessagePublisher {

        private static final String COMANDO = "integrations.";
        private static final long PRAZO_DA_CONFIRMACAO_SEGUNDOS = 5;

        private final RabbitTemplate comandos;
        private final RabbitTemplate eventos;
        private final JsonMapper json;

        private PublicadorAmqp(RabbitTemplate comandos, RabbitTemplate eventos, JsonMapper json) {
            this.comandos = comandos;
            this.eventos = eventos;
            this.json = json;
        }

        @Override
        public void publish(OutboxMessage message) {
            boolean comando = message.eventType().startsWith(COMANDO);
            RabbitTemplate template = comando ? comandos : eventos;
            String exchange = comando ? MessagingConfig.EXCHANGE_DE_COMANDOS : MessagingConfig.EXCHANGE_DE_EVENTOS;
            Message envelope = envelope(message);
            CorrelationData correlacao = new CorrelationData(message.id().toString());
            AtomicBoolean canalAberto = new AtomicBoolean();
            try {
                template.invoke(operacoes -> {
                    canalAberto.set(true);
                    operacoes.send(exchange, message.eventType(), envelope, correlacao);
                    confirmar(operacoes, correlacao);
                    return null;
                });
            } catch (AmqpConnectException | AmqpIOException | AmqpTimeoutException
                    | AmqpResourceNotAvailableException e) {
                throw new BrokerUnavailableException(e);
            } catch (RuntimeException e) {
                if (canalAberto.get()) {
                    throw e;
                }
                throw new BrokerUnavailableException(e);
            }
        }

        private static void confirmar(RabbitOperations operacoes, CorrelationData correlacao) {
            CorrelationData.Confirm confirmacao;
            try {
                confirmacao = correlacao.getFuture().get(PRAZO_DA_CONFIRMACAO_SEGUNDOS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                throw new ConfirmTimeoutException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrompido a espera da confirmacao", e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("falha na confirmacao", e);
            }
            if (!confirmacao.ack()) {
                // Conexão que cai com confirmação pendente também chega como recusa.
                if (!conectado(operacoes)) {
                    throw new BrokerUnavailableException(null);
                }
                throw new IllegalStateException("o broker recusou a mensagem");
            }
            if (correlacao.getReturned() != null) {
                throw new IllegalStateException("mensagem sem fila de destino");
            }
        }

        private static boolean conectado(RabbitOperations operacoes) {
            try {
                return Boolean.TRUE.equals(operacoes.execute(canal -> canal.getConnection().isOpen()));
            } catch (RuntimeException e) {
                return false;
            }
        }

        private Message envelope(OutboxMessage message) {
            JsonNode payload = json.readTree(message.payload());
            Map<String, Object> corpo = new LinkedHashMap<>();
            corpo.put("version", payload.path("version").asInt());
            corpo.put("eventType", message.eventType());
            corpo.put("aggregateType", message.aggregateType());
            corpo.put("aggregateId", message.aggregateId().toString());
            corpo.put("occurredAt", message.occurredAt().toString());
            corpo.put("data", payload.path("data"));
            return MessageBuilder.withBody(json.writeValueAsBytes(corpo))
                    .setMessageId(message.id().toString())
                    .setType(message.eventType())
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .setHeader(CorrelationIdFilter.HEADER, payload.path("correlationId").asString())
                    .build();
        }
    }
}
