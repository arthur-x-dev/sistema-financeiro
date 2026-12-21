package com.fintrack.shared.problem;

/**
 * A regra de negócio recusa a operação por permissão, mesmo para quem não se autenticou (ex.: cadastro fechado):
 * responde 403 {@code forbidden}. A {@code AccessDeniedException} do Spring Security não serve aqui, porque para um
 * chamador anônimo o advice a devolve ao filtro, que responde 401.
 */
public class AcessoProibidoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AcessoProibidoException() {
        super("acesso proibido");
    }
}
