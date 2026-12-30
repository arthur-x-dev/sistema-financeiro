package com.fintrack.integrations.domain.port;

/** Credencial cifrada: o id da chave ({@code credentials_key_id}) e os bytes ({@code credentials_enc}). */
public record EncryptedCredential(String kid, byte[] data) {

    public EncryptedCredential {
        data = data == null ? null : data.clone();
    }

    @Override
    public byte[] data() {
        return data == null ? null : data.clone();
    }
}
