package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.Cota;
import io.github.bucket4j.Bandwidth;
import java.time.Duration;

/** Os tetos por IP (D6), com reposição contínua. Zero fecharia a rota para todo mundo: derruba a partida. */
record TetosPorIp(int loginPorMinuto, int cadastroPorHora) {

    TetosPorIp {
        exigirPositivo(loginPorMinuto, "FINTRACK_LOGIN_LIMIT_PER_IP");
        exigirPositivo(cadastroPorHora, "FINTRACK_SIGNUP_LIMIT_PER_IP");
    }

    int de(Cota cota) {
        return cota == Cota.LOGIN_POR_IP ? loginPorMinuto : cadastroPorHora;
    }

    Bandwidth banda(Cota cota) {
        Duration janela = cota == Cota.LOGIN_POR_IP ? Duration.ofMinutes(1) : Duration.ofHours(1);
        return Bandwidth.builder().capacity(de(cota)).refillGreedy(de(cota), janela).build();
    }

    private static void exigirPositivo(int teto, String variavel) {
        if (teto <= 0) {
            throw new IllegalStateException(variavel + " precisa ser maior que zero");
        }
    }
}
