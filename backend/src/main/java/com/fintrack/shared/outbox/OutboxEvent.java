package com.fintrack.shared.outbox;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * O que um módulo manda para fora. Só leva ids: nada de texto livre, valor, credencial nem dado de pessoa, e por isso
 * os nomes têm formato fechado.
 *
 * @param eventType comando {@code integrations.<nome-com-hifens>} ou evento de domínio em {@code CamelCase}
 */
public record OutboxEvent(String aggregateType, UUID aggregateId, String eventType, Map<String, UUID> data) {

    private static final Pattern AGREGADO = Pattern.compile("[A-Z][A-Za-z]*");
    private static final Pattern TIPO = Pattern.compile("integrations\\.[a-z][a-z-]*|[A-Z][A-Za-z]*");
    private static final Pattern CHAVE = Pattern.compile("[a-z][A-Za-z]*");

    public OutboxEvent {
        exigir(AGREGADO, aggregateType, "aggregateType");
        exigir(TIPO, eventType, "eventType");
        if (aggregateId == null) {
            throw new IllegalArgumentException("aggregateId obrigatorio");
        }
        data = Map.copyOf(data);
        data.keySet().forEach(chave -> exigir(CHAVE, chave, "chave de data"));
    }

    /** A mensagem do erro não repete o valor recusado, que pode ser o dado que não devia estar ali. */
    private static void exigir(Pattern formato, String valor, String campo) {
        if (valor == null || !formato.matcher(valor).matches()) {
            throw new IllegalArgumentException("formato recusado: " + campo);
        }
    }
}
