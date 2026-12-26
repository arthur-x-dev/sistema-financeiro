package com.fintrack.shared.problem;

/** Uma dependência (banco, provedor) não respondeu: 503 {@code provider-unavailable}. A causa vai só para o log. */
public class ServicoIndisponivelException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ServicoIndisponivelException(Throwable causa) {
        super("servico indisponivel", causa);
    }
}
