package com.fintrack.testsupport;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;

/** Espera assíncrona sem {@code Thread.sleep} (ADR-0002 seção 7): até 10 s, sondagem a cada 50 ms. */
public final class Awaits {

    public static final Duration LIMITE_PADRAO = Duration.ofSeconds(10);
    public static final Duration SONDAGEM = Duration.ofMillis(50);

    public static final ConditionFactory PADRAO = com(LIMITE_PADRAO);

    private Awaits() {
    }

    public static ConditionFactory com(Duration limite) {
        return Awaitility.await().atMost(limite).pollInterval(SONDAGEM);
    }
}
