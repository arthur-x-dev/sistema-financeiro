package com.fintrack.integrations.domain.port;

/** O consentimento foi revogado no provedor. */
public final class ConsentRevokedException extends BankConnectorException {

    private static final long serialVersionUID = 1L;

    public ConsentRevokedException() {
        super("consentimento revogado");
    }
}
