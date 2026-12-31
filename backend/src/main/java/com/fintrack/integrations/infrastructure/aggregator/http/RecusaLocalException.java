package com.fintrack.integrations.infrastructure.aggregator.http;

/**
 * A chamada parou do nosso lado (sem vez no prazo ou thread interrompida): não é falha do provedor e não conta no
 * circuito. O {@link Circuito} a troca pelo erro da porta, então ela não sai do cliente.
 */
final class RecusaLocalException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    RecusaLocalException() {
        super("recusa local", null, false, false);
    }
}
