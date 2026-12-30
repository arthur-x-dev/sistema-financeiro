package com.fintrack.integrations.infrastructure.aggregator.http;

import java.time.Duration;

/**
 * O que o provedor respondeu. O corpo já vem limitado ao teto, e vazio quando veio comprimido; {@code espera} é a
 * pedida em {@code Retry-After}, ou nula.
 */
public record Resposta(int status, Duration espera, byte[] corpo) {

    public Resposta {
        corpo = corpo.clone();
    }

    @Override
    public byte[] corpo() {
        return corpo.clone();
    }

    /** Sem o corpo: é dado do provedor e da pessoa. */
    @Override
    public String toString() {
        return "Resposta[status=" + status + "]";
    }
}
