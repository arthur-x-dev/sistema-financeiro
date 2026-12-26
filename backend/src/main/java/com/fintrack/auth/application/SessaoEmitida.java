package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * O par de tokens que o login e o refresh entregam (decisão D7): access token de 15 minutos e refresh opaco de 14 dias, que
 * nunca passa de 30 dias do começo da família. {@code registro} é o que vai ao banco, só com o SHA-256.
 */
record SessaoEmitida(LoginResult resultado, NovoRefreshToken registro) {

    static final Duration VALIDADE_DO_ACCESS = Duration.ofMinutes(15);
    static final Duration VALIDADE_DO_REFRESH = Duration.ofDays(14);
    static final Duration TETO_DA_FAMILIA = Duration.ofDays(30);

    static SessaoEmitida para(VerifiedUser usuario, UUID familia, Instant familiaCriadaEm, Instant agora,
            AccessTokenIssuer emissor) {
        Instant expiraEm = menor(agora.plus(VALIDADE_DO_REFRESH), familiaCriadaEm.plus(TETO_DA_FAMILIA));
        String refresh = TokenOpaco.novo();
        NovoRefreshToken registro = new NovoRefreshToken(UuidCreator.getTimeOrderedEpoch(agora), usuario.id(), familia,
                TokenOpaco.sha256(refresh), agora, expiraEm);
        String access = emissor.issue(usuario.id(), usuario.roles(), UUID.randomUUID(), agora,
                agora.plus(VALIDADE_DO_ACCESS));
        return new SessaoEmitida(
                new LoginResult(access, VALIDADE_DO_ACCESS, refresh, Duration.between(agora, expiraEm)), registro);
    }

    private static Instant menor(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
