package com.fintrack.shared.paging;

/** Parâmetro de paginação fora do contrato; o {@code campo} é o nome do parâmetro da requisição. */
public class PaginacaoInvalidaException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final String campo;

    public PaginacaoInvalidaException(String campo) {
        super("paginacao invalida: " + campo);
        this.campo = campo;
    }

    public String campo() {
        return campo;
    }
}
