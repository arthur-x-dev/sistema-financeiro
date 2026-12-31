package com.fintrack.integrations.domain.port;

/** O aviso não provou a origem. Sem causa; o motivo serve só à métrica e não vai à mensagem. */
public final class InvalidSignatureException extends RuntimeException {

    public enum Reason {
        HEADER,
        SIGNATURE,
        WINDOW
    }

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    public InvalidSignatureException(Reason reason) {
        super("assinatura de webhook invalida");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
