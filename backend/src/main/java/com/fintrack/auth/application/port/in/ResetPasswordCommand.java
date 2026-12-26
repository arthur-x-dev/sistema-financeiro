package com.fintrack.auth.application.port.in;

/** A redefinição da senha com o token do e-mail; token e senha ficam fora do {@code toString()}. */
public record ResetPasswordCommand(String token, String password, String ip) {

    @Override
    public String toString() {
        return "ResetPasswordCommand[]";
    }
}
