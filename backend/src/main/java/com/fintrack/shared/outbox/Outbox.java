package com.fintrack.shared.outbox;

import java.util.UUID;

/** A porta por onde os módulos gravam o que precisa sair pelo broker. */
public interface Outbox {

    /**
     * Grava o evento na transação do chamador, que tem de existir: o evento nasce com o dado, ou não nasce.
     *
     * @return o id da linha, que é o {@code messageId} da mensagem
     */
    UUID append(OutboxEvent event);
}
