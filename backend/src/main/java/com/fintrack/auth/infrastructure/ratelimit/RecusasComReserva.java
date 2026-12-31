package com.fintrack.auth.infrastructure.ratelimit;

import java.time.Duration;
import java.util.Optional;

/** A cota de recusas no Redis, com a memória da instância de reserva. */
record RecusasComReserva(Recusas noRedis, Recusas emMemoria, QuedaParaMemoria queda) implements Recusas {

    @Override
    public Optional<Duration> espera(String ip) {
        return queda.tentar(() -> noRedis.espera(ip), () -> emMemoria.espera(ip));
    }

    @Override
    public void contar(String ip) {
        queda.tentar(() -> {
            noRedis.contar(ip);
            return null;
        }, () -> {
            emMemoria.contar(ip);
            return null;
        });
    }
}
