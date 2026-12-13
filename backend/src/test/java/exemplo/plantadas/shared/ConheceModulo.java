package exemplo.plantadas.shared;

import exemplo.plantadas.users.application.port.in.UserQuery;

/** R4: shared não acessa módulo nenhum, nem pela porta pública. */
public class ConheceModulo {
    UserQuery usuarios;
}
