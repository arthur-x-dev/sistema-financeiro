package com.fintrack.auth.application.port.out;

/** Porta de saída da persistência dos refresh tokens. Participa da transação de quem chama. */
public interface RefreshTokenStore {

    void inserir(NovoRefreshToken token);
}
