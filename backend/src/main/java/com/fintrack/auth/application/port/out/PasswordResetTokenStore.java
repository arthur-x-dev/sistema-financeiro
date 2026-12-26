package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Porta de saída da persistência dos tokens de redefinição. Participa da transação de quem chama. */
public interface PasswordResetTokenStore {

    /** Grava o token e invalida os anteriores do mesmo usuário: só o último link vale. */
    void substituir(NovoTokenDeReset token);

    /** Gasta o token e devolve o dono; vazio se ele não existe, já foi usado ou venceu. Só uma chamada o consegue. */
    Optional<UUID> consumir(byte[] hash, Instant agora);

    /** Invalida o link pendente do usuário, se houver, e devolve quantas linhas mudou. */
    int invalidar(UUID usuario, Instant quando);

    /** Apaga até {@code maximo} tokens que venceram até {@code ate}, inclusive, usados ou não, e devolve quantos. */
    int apagarVencidos(Instant ate, int maximo);
}
