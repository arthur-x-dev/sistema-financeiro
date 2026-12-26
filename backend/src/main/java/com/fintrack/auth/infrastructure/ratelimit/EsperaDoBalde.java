package com.fintrack.auth.infrastructure.ratelimit;

import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import java.util.Optional;

/** Traduz a resposta do Bucket4j para a da porta. */
final class EsperaDoBalde {

    private EsperaDoBalde() {
    }

    static Optional<Duration> de(ConsumptionProbe resposta) {
        return resposta.isConsumed() ? Optional.empty()
                : Optional.of(Duration.ofNanos(resposta.getNanosToWaitForRefill()));
    }
}
