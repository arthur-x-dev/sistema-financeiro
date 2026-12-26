package exemplo.plantadas.security;

import exemplo.plantadas.auth.application.port.in.AuthQuery;

/** Amostra negativa da R13. */
public class SegurancaLimpa {

    private final AuthQuery auth;

    public SegurancaLimpa(AuthQuery auth) {
        this.auth = auth;
    }

    public boolean confere(String token) {
        return auth.vale(token);
    }
}
