package com.fintrack.integrations.infrastructure.crypto;

import java.security.SecureRandom;
import java.util.Base64;

/** Chaves geradas na hora: nenhuma chave em literal, nem no teste. */
final class ChavesDeCifra {

    private static final SecureRandom SORTEIO = new SecureRandom();

    private ChavesDeCifra() {
    }

    static byte[] bytes(int tamanho) {
        byte[] chave = new byte[tamanho];
        SORTEIO.nextBytes(chave);
        return chave;
    }

    static String base64(byte[] chave) {
        return Base64.getEncoder().encodeToString(chave);
    }

    static String nova() {
        return base64(bytes(32));
    }
}
