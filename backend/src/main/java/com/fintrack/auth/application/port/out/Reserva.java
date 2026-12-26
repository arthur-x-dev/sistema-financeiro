package com.fintrack.auth.application.port.out;

import java.time.Duration;

/** O resultado de reservar uma tentativa: quanto esperar (zero: pode tentar) e se a falha dela arma o bloqueio. */
public record Reserva(Duration espera, boolean bloqueiaSeFalhar) {

    public boolean permitida() {
        return espera.isZero();
    }
}
