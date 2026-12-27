package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.out.AccessTokenVerifier;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.CacheDeRevogados;
import com.fintrack.auth.application.port.out.VerifiedAccessToken;
import com.fintrack.users.application.port.in.FindActiveUser;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Autentica um pedido: confere o token, depois a revogação e só então lê o usuário, sem cache. Assim o token forjado não
 * custa consulta, e sair, bloquear, excluir ou mudar o papel de alguém vale já no pedido seguinte.
 */
public final class AuthenticateService implements Authenticate {

    private final AccessTokenVerifier verificador;
    private final CacheDeRevogados cache;
    private final AccessTokensRevogados revogados;
    private final FindActiveUser usuarios;

    public AuthenticateService(AccessTokenVerifier verificador, CacheDeRevogados cache, AccessTokensRevogados revogados,
            FindActiveUser usuarios) {
        this.verificador = Objects.requireNonNull(verificador);
        this.cache = Objects.requireNonNull(cache);
        this.revogados = Objects.requireNonNull(revogados);
        this.usuarios = Objects.requireNonNull(usuarios);
    }

    @Override
    public Optional<AuthenticatedUser> authenticate(String accessToken) {
        return verificador.verify(accessToken)
                .filter(token -> !revogado(token.jti()))
                .flatMap(this::comUsuario);
    }

    /** O «não está» do cache é confirmado no banco: um Redis que reiniciou vazio não ressuscita o token. */
    private boolean revogado(UUID jti) {
        return cache.marcado(jti) || revogados.existe(jti);
    }

    private Optional<AuthenticatedUser> comUsuario(VerifiedAccessToken token) {
        return usuarios.findActive(token.sub())
                .map(usuario -> new AuthenticatedUser(usuario.id(), usuario.roles(), token.jti(), token.expiraEm()));
    }
}
