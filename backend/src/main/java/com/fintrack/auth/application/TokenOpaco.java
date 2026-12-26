package com.fintrack.auth.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/** Os segredos aleatórios de 256 bits que saem para o cliente e dos quais o banco só conhece o SHA-256. */
final class TokenOpaco {

    private static final int BYTES = 32;
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private TokenOpaco() {
    }

    static String novo() {
        byte[] bytes = new byte[BYTES];
        ALEATORIO.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
