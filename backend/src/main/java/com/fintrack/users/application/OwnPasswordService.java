package com.fintrack.users.application;

import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Confere a senha atual e a troca só se ela ainda for a conferida: de duas trocas juntas, uma vale. */
public final class OwnPasswordService implements OwnPassword {

    private final UserStore usuarios;
    private final PasswordHasher hasher;
    private final Clock clock;

    public OwnPasswordService(UserStore usuarios, PasswordHasher hasher, Clock clock) {
        this.usuarios = Objects.requireNonNull(usuarios);
        this.hasher = Objects.requireNonNull(hasher);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Optional<VerifiedUser> check(UUID id, String password) {
        return usuarios.buscarCredencial(id)
                .filter(c -> hasher.matches(password, c.passwordHash()))
                .map(c -> new VerifiedUser(c.id(), c.roles(), c.carimbo()));
    }

    @Override
    public boolean replace(VerifiedUser checked, String newPassword) {
        String hash = hasher.hash(newPassword);
        return usuarios.trocarSenhaSeInalterada(checked.id(), checked.carimbo(), hash, clock.instant());
    }
}
