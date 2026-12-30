package exemplo.plantadas.integrations.application;

import exemplo.plantadas.integrations.infrastructure.aggregator.alfa.AdaptadorAlvo;

/** Violação plantada da R14a: alguém de fora conhece o adaptador. */
public final class UsaAdaptadorDeFora {

    public AdaptadorAlvo adaptador;
}
