package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.in.LimiteDeRecusasDoWebhook;
import com.fintrack.shared.problem.LimiteExcedidoException;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.EstimationProbe;
import java.time.Duration;
import java.util.Optional;

/**
 * O balde das recusas, em qualquer dos armazéns. A espera sai como valor, e não como exceção, para a queda do Redis não
 * ser confundida com a cota esgotada.
 */
interface Recusas extends LimiteDeRecusasDoWebhook {

    int POR_MINUTO = 60;

    /** Vazio: o IP ainda tem cota. */
    Optional<Duration> espera(String ip);

    @Override
    default void exigir(String ip) {
        espera(ip).ifPresent(espera -> {
            throw new LimiteExcedidoException(espera);
        });
    }

    static Bandwidth banda() {
        return Bandwidth.builder().capacity(POR_MINUTO).refillGreedy(POR_MINUTO, Duration.ofMinutes(1)).build();
    }

    static Optional<Duration> de(EstimationProbe estimativa) {
        return estimativa.canBeConsumed() ? Optional.empty()
                : Optional.of(Duration.ofNanos(estimativa.getNanosToWaitForRefill()));
    }
}
