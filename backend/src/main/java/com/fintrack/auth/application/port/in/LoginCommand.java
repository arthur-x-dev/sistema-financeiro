package com.fintrack.auth.application.port.in;

/** O pedido de login; e-mail e senha ficam fora do {@code toString()}. */
public record LoginCommand(String email, String password, String ip) {

    @Override
    public String toString() {
        return "LoginCommand[]";
    }
}
