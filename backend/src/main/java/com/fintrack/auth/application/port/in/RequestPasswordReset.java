package com.fintrack.auth.application.port.in;

/** Pede o link de redefinição da senha. */
public interface RequestPasswordReset {

    /**
     * Volta do mesmo jeito exista ou não a conta: o que depende dela acontece depois, fora desta chamada.
     *
     * @throws com.fintrack.shared.problem.LimiteExcedidoException se o IP ou o e-mail passou do limite
     */
    void request(ForgotPasswordCommand comando);
}
