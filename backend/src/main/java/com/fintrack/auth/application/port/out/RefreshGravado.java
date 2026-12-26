package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.UUID;

/**
 * O estado de um refresh token no banco. {@code familiaCriadaEm} é quando a sessão começou (a linha raiz);
 * {@code usadoEm} e {@code revogadoEm} são nulos enquanto não aconteceram.
 */
public record RefreshGravado(UUID id, UUID usuario, UUID familia, Instant expiraEm, Instant familiaCriadaEm,
        Instant usadoEm, Instant revogadoEm) {
}
