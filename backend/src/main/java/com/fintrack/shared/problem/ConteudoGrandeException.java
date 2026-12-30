package com.fintrack.shared.problem;

/** Passou de um teto do endereço (tamanho ou quantidade): 413 {@code content-too-large}. */
public class ConteudoGrandeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConteudoGrandeException() {
        super("conteudo grande demais");
    }
}
