package com.fintrack.users.application.port.in;

import java.util.Optional;

/** Porta pública que acha a conta ativa de um e-mail. */
public interface FindActiveUserByEmail {

    /**
     * Vazio para usuário inexistente, apagado ou com status diferente de {@code ACTIVE}. O e-mail devolvido é o guardado,
     * que é o único a que se pode escrever: o digitado pode diferir dele.
     */
    Optional<UserContact> findActiveByEmail(String email);
}
