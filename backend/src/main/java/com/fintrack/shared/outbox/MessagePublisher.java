package com.fintrack.shared.outbox;

/** Entrega uma linha do outbox ao broker. */
public interface MessagePublisher {

    /**
     * Só volta depois de o broker confirmar que aceitou a mensagem.
     *
     * @throws BrokerUnavailableException sem conexão com o broker
     * @throws ConfirmTimeoutException a confirmação não veio no prazo
     * @throws RuntimeException qualquer outra falha, que é só desta mensagem
     */
    void publish(OutboxMessage message);
}
