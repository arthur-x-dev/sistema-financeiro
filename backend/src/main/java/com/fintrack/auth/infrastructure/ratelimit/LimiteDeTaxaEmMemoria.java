package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import io.github.bucket4j.Bucket;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/** A reserva do limite para quando o Redis está fora (ADR-0002 M3): vale só nesta instância. */
final class LimiteDeTaxaEmMemoria implements LimiteDeTaxa {

    private final RelogioDoBalde relogio;
    private final TetosDasCotas tetos;
    private final MemoriaLimitada<Bucket> baldes;

    LimiteDeTaxaEmMemoria(Clock clock, int loginPorMinuto, int cadastroPorHora, int esqueciPorHora,
            int maxChaves) {
        this.relogio = new RelogioDoBalde(clock);
        this.tetos = new TetosDasCotas(loginPorMinuto, cadastroPorHora, esqueciPorHora);
        this.baldes = new MemoriaLimitada<>(maxChaves);
    }

    @Override
    public Optional<Duration> consumir(Cota cota, String chave) {
        Bucket balde = baldes.atualizar(cota + ":" + ChavesDoLimite.canonica(cota, chave), atual -> atual != null ? atual
                : Bucket.builder().addLimit(tetos.banda(cota)).withCustomTimePrecision(relogio).build());
        return EsperaDoBalde.de(balde.tryConsumeAndReturnRemaining(1));
    }

    int chaves() {
        return baldes.tamanho();
    }
}
