package com.fintrack.integrations.domain.port;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * O que o front repassa sem interpretar para a pessoa consentir: um endereço ({@code REDIRECT}) ou o token de um
 * componente ({@code WIDGET}), com prazo.
 */
public record Handoff(Type type, URI url, String token, Instant expiresAt) {

    public enum Type {
        REDIRECT,
        WIDGET
    }

    public Handoff {
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (type == Type.REDIRECT && url == null) {
            throw new IllegalArgumentException("handoff REDIRECT sem url");
        }
        if (type == Type.WIDGET && token == null) {
            throw new IllegalArgumentException("handoff WIDGET sem token");
        }
    }

    /** Sem o token e sem o endereço, que leva o token da sessão. */
    @Override
    public String toString() {
        return "Handoff[type=" + type + ", expiresAt=" + expiresAt + "]";
    }
}
