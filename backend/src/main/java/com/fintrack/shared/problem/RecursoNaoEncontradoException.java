package com.fintrack.shared.problem;

/** O recurso não existe ou não pertence a quem pediu: responde 404 {@code not-found}, sem dizer qual dos dois. */
public class RecursoNaoEncontradoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RecursoNaoEncontradoException() {
        super("recurso nao encontrado");
    }
}
