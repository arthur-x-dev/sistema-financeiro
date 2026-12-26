package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.out.AccessTokenVerifier;
import com.fintrack.auth.application.port.out.VerifiedAccessToken;
import com.fintrack.users.application.port.in.FindActiveUser;
import java.util.Objects;
import java.util.Optional;

/**
 * Autentica um pedido: confere o token e só então lê o usuário, uma vez e sem cache. Assim o token forjado não custa
 * consulta, e bloquear, excluir ou mudar o papel de alguém vale já no pedido seguinte.
 */
public final class AuthenticateService implements Authenticate {

    private final AccessTokenVerifier verificador;
    private final FindActiveUser usuarios;

    public AuthenticateService(AccessTokenVerifier verificador, FindActiveUser usuarios) {
        this.verificador = Objects.requireNonNull(verificador);
        this.usuarios = Objects.requireNonNull(usuarios);
    }

    @Override
    public Optional<AuthenticatedUser> authenticate(String accessToken) {
        return verificador.verify(accessToken)
                .map(VerifiedAccessToken::sub)
                .flatMap(usuarios::findActive)
                .map(usuario -> new AuthenticatedUser(usuario.id(), usuario.roles()));
    }
}
