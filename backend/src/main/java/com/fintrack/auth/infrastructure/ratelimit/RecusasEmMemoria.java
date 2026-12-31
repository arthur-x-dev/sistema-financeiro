package com.fintrack.auth.infrastructure.ratelimit;

import io.github.bucket4j.Bucket;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/** A reserva da cota de recusas para quando o Redis está fora (ADR-0002 M3): vale só nesta instância. */
final class RecusasEmMemoria implements Recusas {

    private final RelogioDoBalde relogio;
    private final MemoriaLimitada<Bucket> baldes;

    RecusasEmMemoria(Clock clock, int maxChaves) {
        this.relogio = new RelogioDoBalde(clock);
        this.baldes = new MemoriaLimitada<>(maxChaves);
    }

    @Override
    public Optional<Duration> espera(String ip) {
        return Recusas.de(balde(ip).estimateAbilityToConsume(1));
    }

    @Override
    public void contar(String ip) {
        balde(ip).tryConsume(1);
    }

    private Bucket balde(String ip) {
        return baldes.atualizar(ip, atual -> atual != null ? atual
                : Bucket.builder().addLimit(Recusas.banda()).withCustomTimePrecision(relogio).build());
    }
}
