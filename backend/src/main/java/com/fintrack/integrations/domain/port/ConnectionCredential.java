package com.fintrack.integrations.domain.port;

/** Credencial de uma conexão, em claro. Quem não tem credencial não tem este objeto. */
public record ConnectionCredential(String value) {

    public ConnectionCredential {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("credencial vazia");
        }
    }

    @Override
    public String toString() {
        return "ConnectionCredential[oculta]";
    }
}
