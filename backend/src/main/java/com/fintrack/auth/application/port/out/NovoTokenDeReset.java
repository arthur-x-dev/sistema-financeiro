package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.UUID;

/** O token de redefinição a gravar: só o SHA-256, nunca o token, e nem o hash sai no {@code toString()}. */
public record NovoTokenDeReset(UUID id, UUID usuario, byte[] hash, Instant criadoEm, Instant expiraEm) {

    public NovoTokenDeReset {
        hash = hash.clone();
    }

    @Override
    public byte[] hash() {
        return hash.clone();
    }

    @Override
    public String toString() {
        return "NovoTokenDeReset[id=" + id + "]";
    }
}
