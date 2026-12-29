package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.LoginResult;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.WebUtils;

/**
 * A resposta do login, do refresh, da troca de senha, do logout e da exclusão, e a leitura do cookie: o access token vai só no corpo e o refresh só no cookie {@code fintrack_rt}, que o
 * script da página não lê e que só viaja para {@code /api/v1/auth}.
 */
final class RespostaDeSessao {

    private static final String COOKIE = "fintrack_rt";
    private static final String CAMINHO_DO_COOKIE = "/api/v1/auth";

    private RespostaDeSessao() {
    }

    static ResponseEntity<LoginResponse> de(LoginResult sessao) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(sessao.refreshToken(), sessao.refreshTokenTtl()))
                .body(new LoginResponse(sessao.accessToken(), "Bearer", sessao.accessTokenTtl().toSeconds()));
    }

    /** O fim da sessão: 204, apagando o cookie. */
    static ResponseEntity<Void> encerrada() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    /** O pedido aceito que também encerra a sessão: 202, apagando o cookie. */
    static ResponseEntity<Void> aceitaEEncerrada() {
        return ResponseEntity.accepted().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    /** O refresh token que o navegador mandou, ou nulo se o cookie não veio ou veio vazio. */
    static String refreshTokenDe(HttpServletRequest http) {
        Cookie cookie = WebUtils.getCookie(http, COOKIE);
        return cookie == null || cookie.getValue().isEmpty() ? null : cookie.getValue();
    }

    /** O navegador só apaga o cookie se os atributos forem os mesmos da criação. */
    private static String cookie(String valor, Duration validade) {
        return ResponseCookie.from(COOKIE, valor)
                .path(CAMINHO_DO_COOKIE)
                .maxAge(validade)
                .secure(true)
                .httpOnly(true)
                .sameSite("Strict")
                .build().toString();
    }
}
