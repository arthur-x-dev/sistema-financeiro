package com.fintrack.integrations.infrastructure.aggregator.http;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;

/** A forma dos endereços que um conector aceita. Nada aqui diz o valor recusado. */
public final class Enderecos {

    private Enderecos() {
    }

    /** Endereço {@code http} ou {@code https} absoluto, com host. */
    public static Optional<URI> daWeb(String texto) {
        if (texto == null) {
            return Optional.empty();
        }
        try {
            URI endereco = new URI(texto);
            boolean web = "http".equalsIgnoreCase(endereco.getScheme())
                    || "https".equalsIgnoreCase(endereco.getScheme());
            return web && endereco.getHost() != null ? Optional.of(endereco) : Optional.empty();
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    /** Endereço de um provedor: da web, sem caminho, credencial, consulta nem fragmento. */
    public static Optional<URI> base(String texto) {
        return daWeb(texto).filter(e -> e.getRawUserInfo() == null && e.getRawQuery() == null
                && e.getRawFragment() == null && (e.getRawPath().isEmpty() || "/".equals(e.getRawPath())));
    }
}
