package com.fintrack.integrations.domain.port;

import java.time.Duration;
import java.util.Optional;

/** O provedor não respondeu como devia; dá para tentar de novo, respeitando a espera pedida, se veio. */
public final class ProviderUnavailableException extends BankConnectorException {

    private static final long serialVersionUID = 1L;

    private final Duration retryAfter;

    public ProviderUnavailableException() {
        this(null);
    }

    public ProviderUnavailableException(Duration retryAfter) {
        super("provedor indisponivel");
        this.retryAfter = retryAfter;
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
