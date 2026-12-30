package com.fintrack.integrations.domain.port;

/** A credencial gravada não abre. Sem causa e sem dizer qual conferência falhou. */
public final class UnreadableCredentialException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnreadableCredentialException() {
        super("credencial cifrada ilegivel");
    }
}
