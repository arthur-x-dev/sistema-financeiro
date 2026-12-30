package exemplo.plantadas.integrations.infrastructure.aggregator.alfa;

import exemplo.plantadas.integrations.domain.port.PortaComHttp;
import exemplo.plantadas.integrations.infrastructure.aggregator.http.ClienteHttpComum;

/** Amostra limpa da R14: só a porta, a peça comum e o próprio pacote. */
public final class AdaptadorLimpo {

    public PortaComHttp porta;
    public ClienteHttpComum http;
}
