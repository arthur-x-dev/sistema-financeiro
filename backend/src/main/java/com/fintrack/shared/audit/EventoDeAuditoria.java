package com.fintrack.shared.audit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * O que a trilha registra. {@code ator}, {@code idDaEntidade}, {@code ip} e {@code detalhes} podem ser nulos; o IP chega
 * em claro e só o HMAC dele é gravado.
 */
public record EventoDeAuditoria(UUID ator, String acao, String tipoDaEntidade, UUID idDaEntidade, String ip,
                                Map<String, Object> detalhes) {

    public EventoDeAuditoria {
        detalhes = detalhes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(detalhes));
    }
}
