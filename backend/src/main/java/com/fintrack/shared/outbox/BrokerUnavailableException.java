package com.fintrack.shared.outbox;

/** Não há conexão com o broker: recusada, derrubada ou sem abrir no prazo. */
public class BrokerUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public BrokerUnavailableException(Throwable cause) {
        super("broker indisponivel", cause);
    }
}
