package com.fintrack.shared.messaging;

/** A mensagem que repetir não resolve: o consumidor a manda direto à DLQ. */
public class PermanentMessageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PermanentMessageException(String motivo) {
        super(motivo);
    }
}
