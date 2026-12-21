package com.fintrack.shared.audit;

import com.fintrack.shared.logging.Mascaramento;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Mascara o {@code details} da trilha: todo texto passa por {@link Mascaramento}; o valor de chave sensível some inteiro. */
final class MascaraDeDetalhes {

    private static final Set<String> CHAVES_SENSIVEIS = Set.of("conta", "numeroconta", "token", "accesstoken",
            "refreshtoken", "authorization", "senha", "password");

    private MascaraDeDetalhes() {
    }

    static Map<String, Object> mascarar(Map<String, Object> detalhes) {
        Map<String, Object> saida = new LinkedHashMap<>();
        if (detalhes != null) {
            detalhes.forEach((k, v) -> saida.put(k, valor(k, v)));
        }
        return saida;
    }

    private static Object valor(String chave, Object v) {
        if (v == null) {
            return null;
        }
        if (chave != null && CHAVES_SENSIVEIS.contains(chave.toLowerCase(Locale.ROOT))) {
            return Mascaramento.MASCARA;
        }
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> filho = new LinkedHashMap<>();
            m.forEach((k, x) -> filho.put(String.valueOf(k), valor(String.valueOf(k), x)));
            return filho;
        }
        if (v instanceof Iterable<?> it) {
            List<Object> lista = new ArrayList<>();
            it.forEach(x -> lista.add(valor(null, x)));
            return lista;
        }
        if (v instanceof Number || v instanceof Boolean) {
            return v;
        }
        return Mascaramento.mascarar(v.toString());
    }
}
