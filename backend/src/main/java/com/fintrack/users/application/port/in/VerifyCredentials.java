package com.fintrack.users.application.port.in;

import java.util.Optional;

/** Porta pública que confere e-mail e senha: é por aqui, e só por aqui, que o login conhece o usuário (M-0007). */
public interface VerifyCredentials {

    /**
     * Vazio para qualquer recusa (e-mail inexistente, senha errada, usuário não ativo ou apagado), sem dizer qual. O hash
     * da senha roda uma vez em todo caminho, para que o tempo tampouco diga.
     */
    Optional<VerifiedUser> verify(String email, String password);
}
