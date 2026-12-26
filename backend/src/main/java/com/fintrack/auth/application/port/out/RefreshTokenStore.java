package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Porta de saída da persistência dos refresh tokens. Participa da transação de quem chama. */
public interface RefreshTokenStore {

    /** Grava o primeiro token de uma família. */
    void inserir(NovoRefreshToken token);

    /**
     * Acha o token pelo SHA-256 e trava a família dele até o fim da transação. O estado devolvido é lido depois da trava:
     * já conta o que uma transação concorrente acabou de confirmar.
     */
    Optional<RefreshGravado> travarFamilia(byte[] hash);

    /** Marca o token como usado e grava o sucessor dele. Exige a família travada. */
    void rotacionar(UUID usado, NovoRefreshToken sucessor);

    /** Revoga por reuso o que ainda vale na família e devolve quantas linhas mudou. Exige a família travada. */
    int revogarFamilia(UUID familia, Instant quando);

    /** Encerra todas as sessões do usuário, travando antes cada família, e devolve quantas linhas mudou. */
    int encerrarSessoes(UUID usuario, Instant quando);

    /** Encerra por logout o que ainda vale na família e devolve quantas linhas mudou. Exige a família travada. */
    int encerrarFamilia(UUID familia, Instant quando);

    /**
     * Apaga as famílias em que todos os tokens venceram até {@code ate}, inclusive, e devolve quantas linhas saíram. A que
     * tem um token vivo fica inteira: são os usados que acusam o reuso.
     */
    int apagarFamiliasVencidas(Instant ate, int maximoDeFamilias);
}
