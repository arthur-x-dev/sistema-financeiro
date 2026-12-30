package exemplo.plantadas.integrations.infrastructure.aggregator.beta;

import exemplo.plantadas.integrations.infrastructure.aggregator.alfa.AdaptadorAlvo;

/** Violação plantada da R14a: um adaptador conhece o outro. */
public final class AdaptadorBetaUsaAlfa {

    public AdaptadorAlvo outro;
}
