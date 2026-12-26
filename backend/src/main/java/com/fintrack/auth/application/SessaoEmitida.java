package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.github.f4b6a3.uuid.UuidCreator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * O par de tokens que o login e o refresh entregam (decisão D7): access token de 15 minutos e refresh opaco de 14 dias, que
 * nunca passa de 30 dias do começo da família. {@code registro} é o que vai ao banco, só com o SHA-256.
 */
record SessaoEmitida(LoginResult resultado, NovoRefreshToken registro) {

    static final Duration VALIDADE_DO_ACCESS = Duration.ofMinutes(15);
    static final Duration VALIDADE_DO_REFRESH = Duration.ofDays(14);
    static final Duration TETO_DA_FAMILIA = Duration.ofDays(30);
    private static final int BYTES_DO_REFRESH = 32;
    private static final SecureRandom ALEATORIO = new SecureRandom();

    static SessaoEmitida para(VerifiedUser usuario, UUID familia, Instant familiaCriadaEm, Instant agora,
            AccessTokenIssuer emissor) {
        Instant expiraEm = menor(agora.plus(VALIDADE_DO_REFRESH), familiaCriadaEm.plus(TETO_DA_FAMILIA));
        String refresh = novoRefresh();
        NovoRefreshToken registro = new NovoRefreshToken(UuidCreator.getTimeOrderedEpoch(agora), usuario.id(), familia,
                sha256(refresh), agora, expiraEm);
        String access = emissor.issue(usuario.id(), usuario.roles(), UUID.randomUUID(), agora,
                agora.plus(VALIDADE_DO_ACCESS));
        return new SessaoEmitida(
                new LoginResult(access, VALIDADE_DO_ACCESS, refresh, Duration.between(agora, expiraEm)), registro);
    }

    static byte[] sha256(String texto) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static Instant menor(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static String novoRefresh() {
        byte[] bytes = new byte[BYTES_DO_REFRESH];
        ALEATORIO.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
