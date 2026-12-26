package com.fintrack.shared.problem;

/** Um refresh token já usado foi reapresentado: responde 401 {@code token-reused}, e a sessão inteira já caiu. */
public class TokenReutilizadoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TokenReutilizadoException() {
        super("refresh token reutilizado");
    }
}
