package com.fintrack.auth.application.port.in;

import java.util.Optional;

/** Porta pública que diz de quem é um access token. É a única coisa de {@code auth} que a cadeia de segurança conhece. */
public interface Authenticate {

    /** Vazio para qualquer recusa (token que não vale, usuário bloqueado ou excluído), sem dizer qual. */
    Optional<AuthenticatedUser> authenticate(String accessToken);
}
