package com.fintrack.integrations.domain.port;

/** O aviso não provou a origem. Sem causa e sem detalhe do que falhou. */
public final class InvalidSignatureException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidSignatureException() {
        super("assinatura de webhook invalida");
    }
}
