package com.fintrack.auth.application.port.in;

import java.util.Optional;

/** Abre uma sessão: access token e refresh. */
public interface Login {

    /** Vazio quando as credenciais são recusadas (nunca exceção: a linha da trilha da recusa tem de ficar). */
    Optional<LoginResult> login(LoginCommand comando);
}
