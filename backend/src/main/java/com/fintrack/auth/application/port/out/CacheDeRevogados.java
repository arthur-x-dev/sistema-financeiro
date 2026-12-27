package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.UUID;

/**
 * Atalho para recusar sem ir ao banco. Só o «está» vale: o «não está» pode ser de um cache que reiniciou ou perdeu a
 * gravação. Nunca lança.
 */
public interface CacheDeRevogados {

    void marcar(UUID jti, Instant expiraEm);

    boolean marcado(UUID jti);
}
