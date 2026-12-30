package com.fintrack.integrations.domain.port;

import java.util.UUID;

/** O cofre das credenciais de conexão. O cifrado de uma conexão não abre em outra. */
public interface CredentialCipher {

    EncryptedCredential encrypt(UUID connectionId, ConnectionCredential credential);

    /**
     * Abre a credencial gravada para a conexão.
     *
     * @throws UnreadableCredentialException quando ela não abre, seja qual for o motivo
     */
    ConnectionCredential decrypt(UUID connectionId, EncryptedCredential encrypted);
}
