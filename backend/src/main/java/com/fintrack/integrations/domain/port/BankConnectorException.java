package com.fintrack.integrations.domain.port;

/**
 * Os únicos erros que atravessam o {@link BankConnector}. Nenhum recebe causa: a de um parser ou de um cliente HTTP
 * traz trecho do corpo, que não vai a log.
 */
public abstract sealed class BankConnectorException extends RuntimeException
        permits ConsentExpiredException, ConsentRevokedException, ProviderUnavailableException,
        InvalidPayloadException {

    private static final long serialVersionUID = 1L;

    BankConnectorException(String mensagem) {
        super(mensagem);
    }
}
