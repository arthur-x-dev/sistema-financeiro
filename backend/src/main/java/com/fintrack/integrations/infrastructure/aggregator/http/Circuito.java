package com.fintrack.integrations.infrastructure.aggregator.http;

import com.fintrack.integrations.domain.port.BankConnectorException;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Circuit breaker de um provedor, sobre a operação inteira da porta: com a janela de 20 cheia e metade de falhas, abre
 * por 60 s no relógio da aplicação. Só {@link ProviderUnavailableException} é falha.
 */
final class Circuito {

    private static final Logger LOG = LoggerFactory.getLogger(Circuito.class);
    private static final int JANELA = 20;
    private static final float PERCENTUAL_DE_FALHAS = 50;
    private static final Duration ABERTO = Duration.ofSeconds(60);

    private final CircuitBreaker disjuntor;
    private final Clock relogio;
    private volatile Instant reabre = Instant.EPOCH;

    Circuito(String provedor, Clock relogio) {
        this.relogio = relogio;
        this.disjuntor = CircuitBreaker.of(provedor, CircuitBreakerConfig.custom()
                .slidingWindowSize(JANELA)
                .minimumNumberOfCalls(JANELA)
                .failureRateThreshold(PERCENTUAL_DE_FALHAS)
                .waitDurationInOpenState(ABERTO)
                .clock(relogio)
                .build());
        disjuntor.getEventPublisher().onStateTransition(evento -> {
            if (evento.getStateTransition().getToState() == CircuitBreaker.State.OPEN) {
                reabre = relogio.instant().plus(ABERTO);
            }
        });
    }

    <T> T executar(Supplier<T> operacao) {
        if (!disjuntor.tryAcquirePermission()) {
            throw new ProviderUnavailableException(esperaDoAberto());
        }
        long inicio = disjuntor.getCurrentTimestamp();
        boolean registrada = false;
        try {
            T resultado = operacao.get();
            registrada = true;
            disjuntor.onSuccess(desde(inicio), disjuntor.getTimestampUnit());
            return resultado;
        } catch (RecusaLocalException e) {
            throw new ProviderUnavailableException();
        } catch (ProviderUnavailableException e) {
            registrada = true;
            disjuntor.onError(desde(inicio), disjuntor.getTimestampUnit(), e);
            throw e;
        } catch (BankConnectorException e) {
            // consentimento e payload inválido: o provedor respondeu
            registrada = true;
            disjuntor.onSuccess(desde(inicio), disjuntor.getTimestampUnit());
            throw e;
        } catch (RuntimeException e) {
            // só o nome da classe: a mensagem pode citar o corpo ou o cabeçalho
            LOG.warn("falha inesperada no conector: {}", e.getClass().getName());
            throw new InvalidPayloadException();
        } finally {
            if (!registrada) {
                disjuntor.releasePermission();
            }
        }
    }

    private long desde(long inicio) {
        return disjuntor.getCurrentTimestamp() - inicio;
    }

    private Duration esperaDoAberto() {
        Duration falta = Duration.between(relogio.instant(), reabre);
        return falta.isPositive() ? falta : Duration.ofSeconds(1);
    }
}
