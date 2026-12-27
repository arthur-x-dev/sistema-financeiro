package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.UUID;

/** Porta de saída dos access tokens revogados, a gravação durável: é ela que decide. */
public interface AccessTokensRevogados {

    /** Participa da transação de quem chama; falso se o token já estava revogado. */
    boolean gravar(UUID jti, Instant expiraEm);

    boolean existe(UUID jti);

    /** Apaga até {@code maximo} revogações de tokens que venceram até {@code ate}, inclusive, e devolve quantas. */
    int apagarVencidos(Instant ate, int maximo);
}
