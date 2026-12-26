package com.fintrack.auth.infrastructure.ratelimit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Mapa com teto: a chave vem de quem está do lado de fora, então a memória não pode crescer com ela. Cheio, descarta a
 * chave usada há mais tempo. Cada operação é atômica.
 */
final class MemoriaLimitada<V> {

    private final Map<String, V> valores = new LinkedHashMap<>(16, 0.75f, true);
    private final int maximo;

    MemoriaLimitada(int maximo) {
        this.maximo = maximo;
    }

    /** Troca o valor da chave ({@code null} se não havia) pelo que a função devolve, e o devolve. */
    synchronized V atualizar(String chave, UnaryOperator<V> troca) {
        V novo = troca.apply(valores.get(chave));
        valores.put(chave, novo);
        if (valores.size() > maximo) {
            valores.remove(valores.keySet().iterator().next());
        }
        return novo;
    }

    synchronized void esquecer(String chave) {
        valores.remove(chave);
    }

    synchronized int tamanho() {
        return valores.size();
    }
}
