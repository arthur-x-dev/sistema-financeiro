package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.out.PasswordHasher;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/**
 * Argon2id com os parâmetros do ADR-0001 seção 1 em todos os perfis: sal de 16 bytes, saída de 32, paralelismo 1,
 * memória de 19 MiB (19456 KiB) e 2 iterações. O texto é o PHC ({@code $argon2id$v=19$m=19456,t=2,p=1$...}).
 */
public final class Argon2PasswordHasher implements PasswordHasher {

    private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(16, 32, 1, 19456, 2);

    public Argon2PasswordHasher() {
        // sem estado além do codificador
    }

    @Override
    public String hash(CharSequence password) {
        return encoder.encode(password);
    }

    @Override
    public boolean matches(CharSequence password, String hash) {
        if (hash == null || !hash.startsWith("$argon2")) {
            return false;
        }
        try {
            return encoder.matches(password, hash);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
