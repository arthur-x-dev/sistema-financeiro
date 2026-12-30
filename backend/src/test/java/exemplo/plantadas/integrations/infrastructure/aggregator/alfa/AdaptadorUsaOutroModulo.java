package exemplo.plantadas.integrations.infrastructure.aggregator.alfa;

import exemplo.plantadas.users.application.port.in.UserQuery;

/** Violação plantada da R14a: porta pública de outro módulo passa na R4, mas o adaptador não a vê. */
public final class AdaptadorUsaOutroModulo {

    public UserQuery consulta;
}
