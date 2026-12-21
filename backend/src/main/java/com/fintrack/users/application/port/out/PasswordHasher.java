package com.fintrack.users.application.port.out;

/** Porta de saída do hash de senha (Argon2id, ADR-0001 seção 1). */
public interface PasswordHasher {

    String hash(CharSequence password);

    /** {@code false}, nunca exceção, para um hash que não é do formato esperado. */
    boolean matches(CharSequence password, String hash);
}
