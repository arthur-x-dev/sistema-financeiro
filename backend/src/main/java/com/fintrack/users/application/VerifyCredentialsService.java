package com.fintrack.users.application;

import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.in.VerifyCredentials;
import com.fintrack.users.application.port.out.CredencialArmazenada;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Confere e-mail e senha sem deixar descobrir quem tem conta (ADR-0002 4.2): {@code matches} roda exatamente uma vez em
 * todo caminho e, sem usuário, contra um hash isca feito pelo próprio {@link PasswordHasher} (contra um texto qualquer o
 * Argon2 responderia na hora). O status só é olhado depois do hash.
 */
public final class VerifyCredentialsService implements VerifyCredentials {

    private static final String ATIVO = "ACTIVE";

    private final UserStore usuarios;
    private final PasswordHasher hasher;
    private final String hashIsca;

    public VerifyCredentialsService(UserStore usuarios, PasswordHasher hasher) {
        this.usuarios = Objects.requireNonNull(usuarios);
        this.hasher = Objects.requireNonNull(hasher);
        this.hashIsca = hasher.hash(UUID.randomUUID().toString());
    }

    @Override
    public Optional<VerifiedUser> verify(String email, String password) {
        Optional<CredencialArmazenada> achada = usuarios.buscarPorEmail(email);
        boolean confere = hasher.matches(password, achada.map(CredencialArmazenada::passwordHash).orElse(hashIsca));
        return achada.filter(c -> confere && ATIVO.equals(c.status()))
                .map(c -> new VerifiedUser(c.id(), c.roles(), c.version()));
    }

    @Override
    public boolean stillValid(VerifiedUser user) {
        return usuarios.travarSeInalterado(user.id(), user.version());
    }
}
