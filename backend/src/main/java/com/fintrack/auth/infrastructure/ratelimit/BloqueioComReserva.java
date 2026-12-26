package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;

/** O bloqueio no Redis, com a memória da instância de reserva. */
record BloqueioComReserva(BloqueioDeLogin noRedis, BloqueioDeLogin emMemoria, QuedaParaMemoria queda)
        implements BloqueioDeLogin {

    @Override
    public Reserva reservar(String email) {
        return queda.tentar(() -> noRedis.reservar(email), () -> emMemoria.reservar(email));
    }

    /** O login certo zera os dois: o que sobrou na memória de uma queda antiga não pode bloquear na próxima. */
    @Override
    public void liberar(String email) {
        emMemoria.liberar(email);
        queda.tentar(() -> {
            noRedis.liberar(email);
            return null;
        }, () -> null);
    }
}
