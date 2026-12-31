package com.fintrack.shared.outbox;

/** A mensagem saiu e a confirmação do broker não veio no prazo: a linha fica pendente. */
public class ConfirmTimeoutException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConfirmTimeoutException(Throwable cause) {
        super("confirmacao nao veio no prazo", cause);
    }
}
