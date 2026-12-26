package com.fintrack.auth.application.port.in;

/** O pedido de renovação; o token fica fora do {@code toString()}. */
public record RefreshCommand(String refreshToken, String ip) {

    @Override
    public String toString() {
        return "RefreshCommand[]";
    }
}
