package com.fintrack.users.application;

import com.fintrack.users.application.port.in.ChangePassword;
import com.fintrack.users.application.port.in.UserContact;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Troca a senha: o hash é calculado antes de tocar na linha do usuário, para a trava dela durar pouco. */
public final class ChangePasswordService implements ChangePassword {

    private final UserStore usuarios;
    private final PasswordHasher hasher;
    private final Clock clock;

    public ChangePasswordService(UserStore usuarios, PasswordHasher hasher, Clock clock) {
        this.usuarios = Objects.requireNonNull(usuarios);
        this.hasher = Objects.requireNonNull(hasher);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Optional<UserContact> changePassword(UUID id, String password) {
        String hash = hasher.hash(password);
        return usuarios.trocarSenha(id, hash, clock.instant());
    }
}
