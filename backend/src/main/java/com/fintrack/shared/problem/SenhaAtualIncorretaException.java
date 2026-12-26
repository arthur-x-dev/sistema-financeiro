package com.fintrack.shared.problem;

/** A senha atual não confere na troca de senha. É 400, e não 401, para o cliente não a tomar por sessão vencida. */
public class SenhaAtualIncorretaException extends CampoInvalidoException {

    private static final long serialVersionUID = 1L;

    public SenhaAtualIncorretaException() {
        super("currentPassword", "validation.senha-atual");
    }
}
