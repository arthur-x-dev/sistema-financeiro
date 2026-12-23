package com.fintrack.auth.application.port.in;

import java.time.Duration;

/** A sessão aberta; os tokens ficam fora do {@code toString()}. */
public record LoginResult(String accessToken, Duration accessTokenTtl, String refreshToken, Duration refreshTokenTtl) {

    @Override
    public String toString() {
        return "LoginResult[accessTokenTtl=" + accessTokenTtl + ", refreshTokenTtl=" + refreshTokenTtl + "]";
    }
}
