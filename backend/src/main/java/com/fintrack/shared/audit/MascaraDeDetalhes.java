package com.fintrack.shared.audit;

import com.fintrack.shared.logging.Mascaramento;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Mascara o {@code details} da trilha: todo texto passa por {@link Mascaramento}, o valor de chave sensível some inteiro
 * e o número cujo valor inteiro tem a forma de um cartão também. Os outros números ficam com o mesmo tipo e valor.
 */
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
        if (v instanceof Number n) {
            return temFormaDeCartao(n) ? Mascaramento.MASCARA : n;
        }
        if (v instanceof Boolean) {
            return v;
        }
        return Mascaramento.mascarar(v.toString());
    }

    /** Vale o valor, não o texto: o {@code jsonb} grava {@code 4.1E15} por extenso. Só conta os dígitos, sem escrevê-los. */
    private static boolean temFormaDeCartao(Number numero) {
        BigDecimal valor;
        try {
            valor = new BigDecimal(numero.toString()).stripTrailingZeros();
        } catch (NumberFormatException naoFinito) {
            return false;
        }
        return valor.scale() <= 0 && Mascaramento.temTamanhoDeCartao((long) valor.precision() - valor.scale());
    }
}
