package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.UUID;

/** O refresh a gravar: só o SHA-256, nunca o token. */
public record NovoRefreshToken(UUID id, UUID usuario, UUID familia, byte[] hash, Instant criadoEm, Instant expiraEm) {

    public NovoRefreshToken {
        hash = hash.clone();
    }

    @Override
    public byte[] hash() {
        return hash.clone();
    }
}
