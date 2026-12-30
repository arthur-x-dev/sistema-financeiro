package exemplo.plantadas.integrations.domain.port;

import java.net.http.HttpClient;

/** Violação plantada da R14b: a porta conhece o cliente HTTP. */
public interface PortaComHttp {

    HttpClient cliente();
}
