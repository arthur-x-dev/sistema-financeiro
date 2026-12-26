package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.Cota;
import io.github.bucket4j.Bandwidth;
import java.time.Duration;

/** Os tetos de cada cota (D6), com reposição contínua. Zero fecharia a rota para todo mundo: derruba a partida. */
record TetosDasCotas(int loginPorMinuto, int cadastroPorHora, int esqueciPorHora) {

    /** Fixo, como o bloqueio do login: protege a caixa de entrada de quem nem está pedindo. */
    private static final int ESQUECI_POR_HORA_POR_EMAIL = 3;

    TetosDasCotas {
        exigirPositivo(loginPorMinuto, "FINTRACK_LOGIN_LIMIT_PER_IP");
        exigirPositivo(cadastroPorHora, "FINTRACK_SIGNUP_LIMIT_PER_IP");
        exigirPositivo(esqueciPorHora, "FINTRACK_FORGOT_LIMIT_PER_IP");
    }

    int de(Cota cota) {
        return switch (cota) {
            case LOGIN_POR_IP -> loginPorMinuto;
            case CADASTRO_POR_IP -> cadastroPorHora;
            case ESQUECI_POR_IP -> esqueciPorHora;
            case ESQUECI_POR_EMAIL -> ESQUECI_POR_HORA_POR_EMAIL;
        };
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
