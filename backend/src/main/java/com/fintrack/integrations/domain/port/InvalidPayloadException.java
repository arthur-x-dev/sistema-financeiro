package com.fintrack.integrations.domain.port;

/** A resposta do provedor não cumpre o contrato, ou o arquivo enviado não pode ser lido por inteiro. */
public final class InvalidPayloadException extends BankConnectorException {

    /** Por que um arquivo de extrato foi recusado. */
    public enum Reason {
        TOO_LARGE,
        TOO_MANY_LINES,
        UNRECOGNIZED_FORMAT,
        TRUNCATED,
        FORBIDDEN_MARKUP,
        MISSING_ACCOUNT,
        MULTIPLE_ACCOUNTS,
        INVALID_CURRENCY,
        UNCLOSED_QUOTE,
        MISSING_LAYOUT
    }

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    public InvalidPayloadException() {
        this(null);
    }

    public InvalidPayloadException(Reason reason) {
        super("resposta invalida do provedor");
        this.reason = reason;
    }

    /** Nulo quando a recusa é de uma resposta do provedor. */
    public Reason reason() {
        return reason;
    }
}
