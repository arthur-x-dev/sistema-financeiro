package com.fintrack.shared.problem;

/** O token de redefinição não vale (desconhecido, usado, vencido ou de conta não ativa): 400 no campo {@code token}. */
public class TokenDeRedefinicaoInvalidoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TokenDeRedefinicaoInvalidoException() {
        super("token de redefinicao invalido");
    }
}
