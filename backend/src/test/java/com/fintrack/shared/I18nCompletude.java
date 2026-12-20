package com.fintrack.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * O verificador de completude dos bundles (ADR-0002 B20), separado do teste para {@code I18nCompletudeMordeTest}
 * provar que cada checagem morde com bundles sintéticos.
 */
final class I18nCompletude {

    /**
     * O catálogo de 14 códigos do ADR-0004 seção 2 (os 8 do ADR-0001 §2, {@code internal} e os 5 novos). Escrita
     * à mão, sem ler {@code src/main}: o oráculo não deriva do código que ele julga.
     */
    static final List<String> CODIGOS = List.of(
            "validation", "unauthenticated", "token-reused", "forbidden", "not-found", "conflict", "rate-limited",
            "provider-unavailable", "internal",
            "method-not-allowed", "not-acceptable", "content-too-large", "unsupported-media-type",
            "request-rejected");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)}");
    private static final Pattern CHAVE_DE_PROBLEMA = Pattern.compile("problem\\.([a-z-]+)\\.(title|detail)");

    private I18nCompletude() {
    }

    /** {@code bundles}: nome do arquivo (sem a pasta) → conteúdo. */
    static List<String> divergencias(Map<String, Properties> bundles) {
        List<String> problemas = new ArrayList<>();
        if (!bundles.containsKey("messages.properties")) {
            problemas.add("falta messages.properties");
        }
        if (!bundles.containsKey("messages_pt_BR.properties")) {
            problemas.add("falta messages_pt_BR.properties");
        }
        Map<String, Set<String>> chaves = new TreeMap<>();
        bundles.forEach((nome, p) -> chaves.put(nome, new TreeSet<>(p.stringPropertyNames())));
        Set<String> uniao = new TreeSet<>();
        chaves.values().forEach(uniao::addAll);

        for (String chave : uniao) {
            for (Map.Entry<String, Set<String>> e : chaves.entrySet()) {
                if (!e.getValue().contains(chave)) {
                    problemas.add("chave órfã: '" + chave + "' falta em " + e.getKey());
                }
            }
        }
        bundles.forEach((nome, p) -> verificarValores(nome, p, problemas));
        verificarPlaceholders(bundles, uniao, problemas);

        for (String codigo : CODIGOS) {
            for (String sufixo : List.of("title", "detail")) {
                String chave = "problem." + codigo + "." + sufixo;
                bundles.forEach((nome, p) -> {
                    if (!p.containsKey(chave)) {
                        problemas.add("falta a chave '" + chave + "' em " + nome);
                    }
                });
            }
        }
        bundles.forEach((nome, p) -> verificarTextoUnicoPorCodigo(nome, p, problemas));
        for (String chave : uniao) {
            Matcher m = CHAVE_DE_PROBLEMA.matcher(chave);
            if (m.matches() && !CODIGOS.contains(m.group(1))) {
                problemas.add("chave de problema com código desconhecido: '" + chave + "'");
            }
        }
        return problemas;
    }

    /** C4 do ADR-0004: nenhum erro sai com {@code title}/{@code detail} de outro caso (dois códigos, o mesmo texto). */
    private static void verificarTextoUnicoPorCodigo(String nome, Properties p, List<String> problemas) {
        for (String sufixo : List.of("title", "detail")) {
            Map<String, String> dono = new TreeMap<>();
            for (String codigo : CODIGOS) {
                String valor = p.getProperty("problem." + codigo + "." + sufixo);
                if (valor == null) {
                    continue;
                }
                String anterior = dono.putIfAbsent(valor, codigo);
                if (anterior != null) {
                    problemas.add("texto repetido: '" + codigo + "' e '" + anterior + "' têm o mesmo " + sufixo
                            + " em " + nome);
                }
            }
        }
    }

    private static void verificarValores(String nome, Properties p, List<String> problemas) {
        for (String chave : new TreeSet<>(p.stringPropertyNames())) {
            String valor = p.getProperty(chave);
            if (valor.isBlank()) {
                problemas.add("valor vazio: '" + chave + "' em " + nome);
            } else if (valor.equals(chave)) {
                problemas.add("valor igual à chave: '" + chave + "' em " + nome);
            }
            if (valor.contains("Ã") || valor.contains("\uFFFD")) {
                problemas.add("acentuação corrompida (arquivo não está em UTF-8?): '" + chave + "' em " + nome);
            }
        }
    }

    private static void verificarPlaceholders(Map<String, Properties> bundles, Set<String> chaves,
            List<String> problemas) {
        for (String chave : chaves) {
            Map<String, Set<String>> porArquivo = new TreeMap<>();
            bundles.forEach((nome, p) -> {
                if (p.containsKey(chave)) {
                    Set<String> indices = new TreeSet<>();
                    Matcher m = PLACEHOLDER.matcher(p.getProperty(chave));
                    while (m.find()) {
                        indices.add(m.group(1));
                    }
                    porArquivo.put(nome, indices);
                }
            });
            if (porArquivo.values().stream().distinct().count() > 1) {
                problemas.add("placeholders diferentes para '" + chave + "': " + porArquivo);
            }
        }
    }
}
