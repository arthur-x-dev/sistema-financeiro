package exemplo.plantadas.auth.application;

import exemplo.plantadas.users.application.port.in.UserQuery;

/** Amostra NEGATIVA de R4 (e de R12): outro módulo só pela porta pública. */
public class AcessaPortaPublica {
    UserQuery usuarios;
}
