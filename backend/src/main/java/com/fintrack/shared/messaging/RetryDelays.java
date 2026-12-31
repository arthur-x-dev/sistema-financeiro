package com.fintrack.shared.messaging;

import java.time.Duration;

/** A espera do consumidor entre uma tentativa e outra (ADR-0001, seção 5): 1 s dobrando até 30 s, com jitter de 25%. */
public final class RetryDelays {

    /** A primeira e as 4 repetições. */
    public static final int ATTEMPTS = 5;

    private static final long PRIMEIRA_MS = 1000;
    private static final long TETO_MS = 30_000;
    /** A partir da sexta repetição a espera já passou do teto. */
    private static final int DOBRAS_ATE_O_TETO = 5;

    private RetryDelays() {
    }

    /**
     * @param repeticao a partir de 1
     * @param sorteio de 0 (25% a menos) a 1000 (25% a mais); inteiro, porque dinheiro e afins não admitem
     *        ponto flutuante em {@code shared} (R7)
     */
    public static Duration delay(int repeticao, int sorteio) {
        long nominal = Math.min(TETO_MS, PRIMEIRA_MS << Math.min(repeticao - 1, DOBRAS_ATE_O_TETO));
        long comJitter = nominal * (1500 + sorteio) / 2000;
        return Duration.ofMillis(Math.min(TETO_MS, comJitter));
    }
}
