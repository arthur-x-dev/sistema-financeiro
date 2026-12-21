package com.fintrack.shared.audit;

/**
 * Porta da trilha de auditoria (ADR-0001 seções 2, 3 e 8). Só acrescenta: não há como alterar nem apagar um registro
 * por aqui (e o papel do banco da aplicação tampouco pode). Participa da transação de quem chama.
 */
public interface TrilhaDeAuditoria {

    /**
     * Grava o evento com o instante do {@code Clock}, o correlationId do MDC, o IP só como HMAC e os detalhes mascarados.
     *
     * @throws IllegalArgumentException se a ação ou o tipo da entidade for nulo, vazio ou em branco
     */
    void registrar(EventoDeAuditoria evento);
}
