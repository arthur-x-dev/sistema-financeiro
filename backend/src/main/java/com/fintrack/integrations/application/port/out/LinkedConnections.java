package com.fintrack.integrations.application.port.out;

import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** As conexões vistas pela referência do provedor, na transação de quem chama. */
public interface LinkedConnections {

    /** @param credential pode ser nula */
    record Linked(UUID id, UUID userId, ConnectionStatus status, EncryptedCredential credential) {
    }

    Optional<Linked> findByRef(String provider, String providerRef);

    /**
     * Grava o que o provedor disse. Ir a {@code REVOKED} apaga a credencial. Com {@code to} igual a {@code from}, só o
     * prazo do consentimento é renovado: o motivo gravado fica, e sem prazo diferente nada muda.
     *
     * @param reason           pode ser nulo
     * @param consentExpiresAt nulo mantém o prazo gravado
     * @return {@code false} quando nada muda, o que inclui a conexão já não estar em {@code from}
     */
    boolean update(UUID id, ConnectionStatus from, ConnectionStatus to, String reason, Instant consentExpiresAt,
            Instant when);
}
