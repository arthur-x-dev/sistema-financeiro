package com.fintrack.notifications.application.port.in;

/** Um e-mail de texto simples. O corpo pode levar um segredo (o link de redefinição): nada dele sai no {@code toString()}. */
public record Email(String to, String subject, String body) {

    @Override
    public String toString() {
        return "Email[]";
    }
}
