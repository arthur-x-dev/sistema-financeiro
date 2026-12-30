package com.fintrack.integrations.domain.port;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** Cabeçalhos do aviso recebido. O nome não tem caixa, e as repetições são todas guardadas. */
public record WebhookHeaders(Map<String, List<String>> values) {

    public WebhookHeaders {
        Map<String, List<String>> porNome = new HashMap<>();
        values.forEach((nome, lista) -> porNome.merge(chave(nome), List.copyOf(lista),
                (antes, depois) -> Stream.concat(antes.stream(), depois.stream()).toList()));
        values = Map.copyOf(porNome);
    }

    public List<String> all(String nome) {
        return values.getOrDefault(chave(nome), List.of());
    }

    private static String chave(String nome) {
        return nome.toLowerCase(Locale.ROOT);
    }

    /** Sem os valores: levam a assinatura e, às vezes, credencial. */
    @Override
    public String toString() {
        return "WebhookHeaders[" + values.size() + " cabecalhos]";
    }
}
