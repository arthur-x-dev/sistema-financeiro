package com.fintrack.shared.problem;

import java.time.Duration;

/** Limite de taxa excedido: responde 429 {@code rate-limited} com {@code Retry-After}. */
public class LimiteExcedidoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient Duration retryAfter;

    public LimiteExcedidoException(Duration retryAfter) {
        super("limite excedido");
        this.retryAfter = retryAfter == null ? Duration.ZERO : retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }

    /** Segundos inteiros, arredondados para cima e nunca menores que 1. */
    public long retryAfterEmSegundos() {
        long ms = retryAfter.toMillis();
        long segundos = ms / 1000 + (ms % 1000 == 0 ? 0 : 1);
        return Math.max(1, segundos);
    }
}
