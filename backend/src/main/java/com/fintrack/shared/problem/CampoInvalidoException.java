package com.fintrack.shared.problem;

/** Um campo do pedido que a anotação de validação não alcança: 400 {@code validation}, com o texto da chave no campo. */
public class CampoInvalidoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String campo;
    private final String chave;

    public CampoInvalidoException(String campo, String chave) {
        super("campo invalido: " + campo);
        this.campo = campo;
        this.chave = chave;
    }

    public String campo() {
        return campo;
    }

    /** A chave da mensagem em {@code messages*.properties}. */
    public String chave() {
        return chave;
    }
}
