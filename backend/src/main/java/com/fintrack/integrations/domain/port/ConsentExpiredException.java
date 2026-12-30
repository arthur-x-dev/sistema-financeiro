package com.fintrack.integrations.domain.port;

/** O consentimento venceu: a pessoa precisa consentir de novo. */
public final class ConsentExpiredException extends BankConnectorException {

    private static final long serialVersionUID = 1L;

    public ConsentExpiredException() {
        super("consentimento vencido");
    }
}
