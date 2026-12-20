package com.fintrack.shared.problem;

/** O estado atual do recurso impede a operação: responde 409 {@code conflict}. */
public class ConflitoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConflitoException() {
        super("conflito de estado");
    }
}
