package com.fintrack.auth.application.port.in;

/** Porta de entrada do expurgo do que já venceu. */
public interface PurgeExpiredTokens {

    Expurgo purge();

    /** Quantas linhas saíram de cada tabela. */
    record Expurgo(int acessosRevogados, int refreshTokens, int tokensDeSenha) {
    }
}
