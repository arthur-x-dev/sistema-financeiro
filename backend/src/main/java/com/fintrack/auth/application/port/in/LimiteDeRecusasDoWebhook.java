package com.fintrack.auth.application.port.in;

/** A cota, por IP, de avisos de webhook recusados pela assinatura. Só a recusa conta. */
public interface LimiteDeRecusasDoWebhook {

    /** Não gasta nada; com a cota do IP esgotada lança {@code LimiteExcedidoException}. */
    void exigir(String ip);

    /** Conta uma recusa deste IP. */
    void contar(String ip);
}
