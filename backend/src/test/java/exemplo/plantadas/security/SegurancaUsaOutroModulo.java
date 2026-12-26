package exemplo.plantadas.security;

import exemplo.plantadas.users.application.port.in.UserQuery;

/** Violação plantada da R13a: porta pública, mas de outro módulo que não {@code auth}. */
public class SegurancaUsaOutroModulo {

    public UserQuery usuarios(UserQuery consulta) {
        return consulta;
    }
}
