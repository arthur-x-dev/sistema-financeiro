package com.fintrack.auth.application.port.in;

/** O pedido de redefinição; o e-mail fica fora do {@code toString()}. */
public record ForgotPasswordCommand(String email, String ip) {

    @Override
    public String toString() {
        return "ForgotPasswordCommand[]";
    }
}
