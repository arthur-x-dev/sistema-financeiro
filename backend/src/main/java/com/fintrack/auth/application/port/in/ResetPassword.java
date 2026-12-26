package com.fintrack.auth.application.port.in;

/** Troca a senha com o token do e-mail e encerra todas as sessões da conta. */
public interface ResetPassword {

    /** @throws com.fintrack.shared.problem.TokenDeRedefinicaoInvalidoException se o token não vale, sem dizer por quê */
    void reset(ResetPasswordCommand comando);
}
