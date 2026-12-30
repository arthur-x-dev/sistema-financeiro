package com.fintrack.shared.messaging;

import com.fintrack.shared.web.CorrelationIdFilter;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import org.aopalliance.intercept.MethodInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.boot.rabbitmq.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.util.ErrorHandler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;

/**
 * A fábrica padrão do {@code @RabbitListener}: correlação no MDC, 5 tentativas com espera e, esgotadas, DLQ.
 *
 * <p>Nenhum log daqui leva corpo nem mensagem de exceção; o recuperador e o tratador de erro da biblioteca, que
 * imprimem os dois, são substituídos.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
class ConsumidorConfig {

    private static final Logger LOG = LoggerFactory.getLogger(ConsumidorConfig.class);
    private static final Pattern UUID_CANONICO = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final SecureRandom SORTEIO = new SecureRandom();

    @Bean
    SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer, ConnectionFactory conexoes) {
        SimpleRabbitListenerContainerFactory fabrica = new SimpleRabbitListenerContainerFactory();
        configurer.configure(fabrica, conexoes);
        fabrica.setDefaultRequeueRejected(false);
        fabrica.setErrorHandler(tratadorSemTexto());
        // A ordem importa: a correlação envolve as tentativas e o recuperador.
        fabrica.setAdviceChain(correlacao(), RetryInterceptorBuilder.stateless()
                .retryPolicy(politica())
                .recoverer(paraADlq())
                .build());
        return fabrica;
    }

    private static MethodInterceptor correlacao() {
        return chamada -> {
            Object recebido = null;
            for (Object argumento : chamada.getArguments()) {
                if (argumento instanceof Message mensagem) {
                    recebido = mensagem.getMessageProperties().getHeader(CorrelationIdFilter.HEADER);
                }
            }
            // Só UUID passa; qualquer outro texto de fora vira um id novo.
            MDC.put(CorrelationIdFilter.CHAVE,
                    CorrelationIdFilter.idPara(recebido == null ? null : recebido.toString()));
            try {
                return chamada.proceed();
            } finally {
                MDC.remove(CorrelationIdFilter.CHAVE);
            }
        };
    }

    /** Toda falha se repete, {@code Error} inclusive, menos a marcada como definitiva. */
    private static RetryPolicy politica() {
        return new RetryPolicy() {
            @Override
            public boolean shouldRetry(Throwable falha) {
                for (Throwable causa = falha; causa != null; causa = causa.getCause()) {
                    if (causa instanceof PermanentMessageException) {
                        return false;
                    }
                }
                return true;
            }

            @Override
            public BackOff getBackOff() {
                return ConsumidorConfig::esperas;
            }
        };
    }

    private static BackOffExecution esperas() {
        int[] repeticao = {0};
        return () -> {
            repeticao[0]++;
            if (repeticao[0] >= RetryDelays.ATTEMPTS) {
                return BackOffExecution.STOP;
            }
            Duration espera = RetryDelays.delay(repeticao[0], SORTEIO.nextInt(1001));
            return espera.toMillis();
        };
    }

    private static MessageRecoverer paraADlq() {
        return (mensagem, falha) -> {
            Throwable causa = falha;
            while (causa.getCause() != null) {
                causa = causa.getCause();
            }
            LOG.warn("mensagem recusada para a dlq: id={} fila={} erro={}", idSeguro(mensagem),
                    mensagem.getMessageProperties().getConsumerQueue(), causa.getClass().getName());
            throw new AmqpRejectAndDontRequeueException("mensagem recusada");
        };
    }

    /** O {@code messageId} vem de fora: só vai para o log se for um UUID. */
    private static String idSeguro(Message mensagem) {
        String id = mensagem.getMessageProperties().getMessageId();
        return id != null && UUID_CANONICO.matcher(id).matches() ? UUID.fromString(id).toString() : "-";
    }

    private static ErrorHandler tratadorSemTexto() {
        return falha -> {
            // A recusa para a DLQ já foi registrada pelo recuperador.
            if (!(falha instanceof AmqpRejectAndDontRequeueException)) {
                LOG.warn("falha no consumidor ({})", falha.getClass().getName());
            }
        };
    }
}
