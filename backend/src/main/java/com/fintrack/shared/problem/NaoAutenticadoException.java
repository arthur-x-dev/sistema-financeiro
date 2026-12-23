package com.fintrack.shared.problem;

/**
 * A lógica de uma rota pública recusou a credencial (ex.: login): responde 401 {@code unauthenticated}. Não leva o motivo,
 * de propósito: toda recusa é igual para quem chama.
 */
public class NaoAutenticadoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NaoAutenticadoException() {
        super("nao autenticado");
    }
}
