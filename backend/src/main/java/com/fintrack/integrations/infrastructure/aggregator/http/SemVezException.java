package com.fintrack.integrations.infrastructure.aggregator.http;

/** O nosso limite não deu vez: o provedor não foi chamado. Não sai deste pacote. */
final class SemVezException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    SemVezException() {
        super("sem vez no limite de chamadas", null, false, false);
    }
}
