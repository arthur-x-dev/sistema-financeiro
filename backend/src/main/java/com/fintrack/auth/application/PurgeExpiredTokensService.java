package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.PurgeExpiredTokens;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.IntSupplier;

/** Apaga o que venceu em lotes pequenos, um comando por lote, para não prender as tabelas do login. */
public final class PurgeExpiredTokensService implements PurgeExpiredTokens {

    /** Uma instância com o relógio atrasado ainda aceitaria o token cuja revogação saísse antes disso. */
    private static final Duration FOLGA = Duration.ofMinutes(1);
    private static final int LOTE = 500;

    private final AccessTokensRevogados acessos;
    private final RefreshTokenStore sessoes;
    private final PasswordResetTokenStore redefinicoes;
    private final Clock clock;

    public PurgeExpiredTokensService(AccessTokensRevogados acessos, RefreshTokenStore sessoes,
            PasswordResetTokenStore redefinicoes, Clock clock) {
        this.acessos = Objects.requireNonNull(acessos);
        this.sessoes = Objects.requireNonNull(sessoes);
        this.redefinicoes = Objects.requireNonNull(redefinicoes);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Expurgo purge() {
        Instant ate = clock.instant().minus(FOLGA);
        return new Expurgo(ateAcabar(() -> acessos.apagarVencidos(ate, LOTE)),
                ateAcabar(() -> sessoes.apagarFamiliasVencidas(ate, LOTE)),
                ateAcabar(() -> redefinicoes.apagarVencidos(ate, LOTE)));
    }

    private static int ateAcabar(IntSupplier lote) {
        int total = 0;
        int apagadas = lote.getAsInt();
        while (apagadas > 0) {
            total += apagadas;
            apagadas = lote.getAsInt();
        }
        return total;
    }
}
