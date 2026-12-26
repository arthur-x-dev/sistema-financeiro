package com.fintrack.auth.infrastructure.ratelimit;

import java.time.Duration;

/** Os números do bloqueio progressivo (D6): a 5ª falha bloqueia por 1 minuto e cada nova falha dobra, até 15. */
final class RegraDoBloqueio {

    static final int FALHAS_ATE_BLOQUEAR = 5;
    static final Duration PRIMEIRO_BLOQUEIO = Duration.ofMinutes(1);
    static final Duration BLOQUEIO_MAXIMO = Duration.ofMinutes(15);

    /** Quanto a contagem e o degrau vivem depois da última tentativa permitida. */
    static final Duration MEMORIA = Duration.ofHours(24);

    private RegraDoBloqueio() {
    }

    /** O bloqueio que vale depois de {@code falhas} falhas; zero enquanto não chega ao limiar. */
    static Duration bloqueioDepoisDe(int falhas) {
        Duration bloqueio = Duration.ZERO;
        for (int i = FALHAS_ATE_BLOQUEAR; i <= falhas && bloqueio.compareTo(BLOQUEIO_MAXIMO) < 0; i++) {
            bloqueio = bloqueio.isZero() ? PRIMEIRO_BLOQUEIO : bloqueio.multipliedBy(2);
        }
        return bloqueio.compareTo(BLOQUEIO_MAXIMO) > 0 ? BLOQUEIO_MAXIMO : bloqueio;
    }
}
