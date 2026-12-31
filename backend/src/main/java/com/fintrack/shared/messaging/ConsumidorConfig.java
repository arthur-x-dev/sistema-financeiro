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
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.boot.rabbitmq.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.Retryable;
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
        // Por contêiner: a cadeia precisa saber se é o dela que está parando.
        fabrica.setContainerCustomizer(container -> {
            ThreadLocal<Boolean> interrompida = new ThreadLocal<>();
            // A ordem importa: a correlação envolve as tentativas e o recuperador; a última envolve cada tentativa.
            container.setAdviceChain(correlacao(), RetryInterceptorBuilder.stateless()
                    .retryPolicy(politica())
                    .retryListener(anotarInterrupcao(interrompida))
                    .recoverer(recuperador(container, interrompida))
                    .build(), semInterrupcaoDoConsumidor(container));
        });
        return fabrica;
    }

    /**
     * Só a parada do contêiner interrompe as tentativas. O {@code interrupt()} que o próprio consumidor deixa na
     * thread é limpo: sem isso a espera seguinte lançaria, e a mensagem ficaria indo e voltando da fila sem fim.
     */
    private static MethodInterceptor semInterrupcaoDoConsumidor(SimpleMessageListenerContainer container) {
        return chamada -> {
            try {
                return chamada.proceed();
            } finally {
                if (container.isActive()) {
                    Thread.interrupted();
                }
            }
        };
    }

    /** A espera entre tentativas interrompida chega ao recuperador como se as tentativas tivessem acabado. */
    private static RetryListener anotarInterrupcao(ThreadLocal<Boolean> interrompida) {
        return new RetryListener() {
            @Override
            public void onRetryPolicyInterruption(RetryPolicy policy, Retryable<?> retryable, RetryException falha) {
                interrompida.set(true);
            }
        };
    }

    /**
     * À DLQ vai só o que esgotou as tentativas ou é definitivo. O que a parada interrompeu volta à fila, também quando
     * ela pegou a última tentativa no meio.
     */
    private static MessageRecoverer recuperador(SimpleMessageListenerContainer container,
            ThreadLocal<Boolean> interrompida) {
        MessageRecoverer paraADlq = paraADlq();
        return (mensagem, falha) -> {
            boolean naEspera = interrompida.get() != null;
            interrompida.remove();
            // Quem engole a InterruptedException deixa só a flag, lida aqui sem ser limpa.
            boolean cortada = temNaCadeia(falha, InterruptedException.class) || Thread.currentThread().isInterrupted();
            if (naEspera || !container.isActive() && cortada) {
                LOG.info("parada no meio das tentativas, mensagem devolvida a fila: id={} fila={}", idSeguro(mensagem),
                        mensagem.getMessageProperties().getConsumerQueue());
                // Dentro de uma ListenerExecutionFailedException, a única que o laço do consumidor trata sem avisar.
                throw new ListenerExecutionFailedException("mensagem devolvida",
                        new ImmediateRequeueAmqpException("parada no meio das tentativas"), mensagem);
            }
            paraADlq.recover(mensagem, falha);
        };
    }

    private static boolean temNaCadeia(Throwable falha, Class<? extends Throwable> tipo) {
        for (Throwable causa = falha; causa != null; causa = causa.getCause()) {
            if (tipo.isInstance(causa)) {
                return true;
            }
        }
        return false;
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
                return !temNaCadeia(falha, PermanentMessageException.class);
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
            // A recusa para a DLQ e a devolução à fila já foram registradas pelo recuperador.
            if (!(falha instanceof AmqpRejectAndDontRequeueException)
                    && !temNaCadeia(falha, ImmediateRequeueAmqpException.class)) {
                LOG.warn("falha no consumidor ({})", falha.getClass().getName());
            }
        };
    }
}
