package com.fintrack.users.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Porta pública que troca a senha, na transação de quem chama. Não encerra sessões: elas são do módulo {@code auth}. */
public interface ChangePassword {

    /** Vazio, sem trocar nada, se o usuário não está {@code ACTIVE}. */
    Optional<UserContact> changePassword(UUID id, String password);
}
