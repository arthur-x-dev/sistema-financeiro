package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.LoginResult;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;

/**
 * A resposta do login e do refresh: o access token vai só no corpo e o refresh só no cookie {@code fintrack_rt}, que o
 * script da página não lê e que só viaja para {@code /api/v1/auth}.
 */
final class RespostaDeSessao {

    static final String COOKIE = "fintrack_rt";
    private static final String CAMINHO_DO_COOKIE = "/api/v1/auth";

    private RespostaDeSessao() {
    }

    static ResponseEntity<LoginResponse> de(LoginResult sessao) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE, sessao.refreshToken())
                .path(CAMINHO_DO_COOKIE)
                .maxAge(sessao.refreshTokenTtl())
                .secure(true)
                .httpOnly(true)
                .sameSite("Strict")
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(new LoginResponse(sessao.accessToken(), "Bearer", sessao.accessTokenTtl().toSeconds()));
    }
}
