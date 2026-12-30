package com.fintrack.integrations.infrastructure.aggregator.http;

import java.util.Map;

/** O caminho até o provedor dentro de uma operação guardada pelo circuito. */
@FunctionalInterface
public interface Canal {

    /**
     * Faz um pedido. {@code caminho} começa em {@code /} e já vem codificado; {@code corpo} nulo é pedido sem corpo, e
     * o que vai é JSON.
     */
    Resposta enviar(String metodo, String caminho, Map<String, String> cabecalhos, byte[] corpo);
}
