package com.fintrack.auth.infrastructure.ratelimit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tenta o Redis e, se ele falhar, usa a memória da instância (ADR-0002 M3): o limite nunca abre nem vira 500. Cada queda
 * conta em {@code fintrack.ratelimit.fallback}; o log sai só na mudança, para não ser inundado.
 */
final class QuedaParaMemoria {

    private static final Logger LOG = LoggerFactory.getLogger(QuedaParaMemoria.class);

    private final Counter quedas;
    private final AtomicBoolean fora = new AtomicBoolean();

    QuedaParaMemoria(MeterRegistry medidas) {
        this.quedas = Counter.builder("fintrack.ratelimit.fallback")
                .description("Operacoes do limite de tentativas atendidas em memoria porque o Redis falhou")
                .register(medidas);
    }

    <T> T tentar(Supplier<T> noRedis, Supplier<T> emMemoria) {
        try {
            T resposta = noRedis.get();
            if (fora.compareAndSet(true, false)) {
                LOG.info("limite de tentativas de volta ao Redis");
            }
            return resposta;
        } catch (RuntimeException e) {
            quedas.increment();
            if (fora.compareAndSet(false, true)) {
                LOG.warn("limite de tentativas em memoria: o Redis falhou ({})", e.getClass().getName());
            }
            return emMemoria.get();
        }
    }
}
