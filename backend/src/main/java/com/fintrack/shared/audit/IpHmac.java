package com.fintrack.shared.audit;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA256 do IP com a chave do ambiente: dá para contar acessos do mesmo IP sem poder ler o IP (ADR-0001 seção 8).
 * A chave é o texto UTF-8 da variável (não base64), com no mínimo 32 caracteres.
 */
public final class IpHmac {

    /** Tamanho mínimo da chave, em caracteres. */
    public static final int TAMANHO_MINIMO_DA_CHAVE = 32;

    private static final String ALGORITMO = "HmacSHA256";

    private final byte[] chave;

    public IpHmac(String chave) {
        if (chave == null || chave.isBlank() || chave.length() < TAMANHO_MINIMO_DA_CHAVE) {
            throw new IllegalArgumentException(
                    "a chave do HMAC do IP precisa de pelo menos " + TAMANHO_MINIMO_DA_CHAVE + " caracteres");
        }
        this.chave = chave.getBytes(StandardCharsets.UTF_8);
    }

    /** O HMAC-SHA256 (32 bytes) do IP, como ele chegou. */
    public byte[] de(String ip) {
        try {
            Mac mac = Mac.getInstance(ALGORITMO);
            mac.init(new SecretKeySpec(chave, ALGORITMO));
            return mac.doFinal(ip.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 indisponivel", e);
        }
    }
}
