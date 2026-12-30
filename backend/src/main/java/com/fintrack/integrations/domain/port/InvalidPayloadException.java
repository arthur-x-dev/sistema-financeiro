package com.fintrack.integrations.domain.port;

/** A resposta do provedor não cumpre o contrato. */
public final class InvalidPayloadException extends BankConnectorException {

    private static final long serialVersionUID = 1L;

    public InvalidPayloadException() {
        super("resposta invalida do provedor");
    }
}
