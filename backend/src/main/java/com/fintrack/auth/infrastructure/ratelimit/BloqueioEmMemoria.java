package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** A reserva do bloqueio para quando o Redis está fora (ADR-0002 M3): vale só nesta instância. */
final class BloqueioEmMemoria implements BloqueioDeLogin {

    private final Clock clock;
    private final MemoriaLimitada<Estado> estados;

    BloqueioEmMemoria(Clock clock, int maxChaves) {
        this.clock = clock;
        this.estados = new MemoriaLimitada<>(maxChaves);
    }

    @Override
    public Reserva reservar(String email) {
        // o relógio é lido dentro da atualização: lido antes, duas tentativas juntas poderiam contar fora de ordem
        return estados.atualizar(ChavesDoLimite.normalizar(email), anterior -> seguinte(anterior, clock.instant()))
                .resposta();
    }

    @Override
    public void liberar(String email) {
        estados.esquecer(ChavesDoLimite.normalizar(email));
    }

    int chaves() {
        return estados.tamanho();
    }

    private static Estado seguinte(Estado anterior, Instant agora) {
        int falhas = 0;
        if (anterior != null && agora.isBefore(anterior.ultima().plus(RegraDoBloqueio.MEMORIA))) {
            falhas = anterior.falhas();
            Instant fim = anterior.ultima().plus(RegraDoBloqueio.bloqueioDepoisDe(falhas));
            if (falhas >= RegraDoBloqueio.FALHAS_ATE_BLOQUEAR && agora.isBefore(fim)) {
                return new Estado(falhas, anterior.ultima(), new Reserva(Duration.between(agora, fim), false));
            }
        }
        falhas++;
        return new Estado(falhas, agora,
                new Reserva(Duration.ZERO, falhas >= RegraDoBloqueio.FALHAS_ATE_BLOQUEAR));
    }

    /** Falhas contadas, o instante da última tentativa permitida e o que foi respondido por último. */
    private record Estado(int falhas, Instant ultima, Reserva resposta) {
    }
}
