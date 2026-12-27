package com.fintrack.users.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Porta pública da troca da própria senha. Não encerra sessões: elas são do módulo {@code auth}. */
public interface OwnPassword {

    /** Confere a senha atual; vazio se está errada ou se a conta não está {@code ACTIVE}. */
    Optional<VerifiedUser> check(UUID id, String password);

    /** Troca a senha na transação de quem chama; falso, sem trocar, se ela já não é a que foi conferida. */
    boolean replace(VerifiedUser checked, String newPassword);
}
