package com.fintrack.integrations.domain.statement;

/** Linha recusada: o número dela no arquivo (a partir de 1) e o motivo, nunca o texto. */
public record LineError(int line, Code code) {

    public enum Code {
        LINE_TOO_LONG,
        MISSING_COLUMN,
        EXTRA_COLUMN,
        MALFORMED_QUOTE,
        INVALID_DATE,
        INVALID_AMOUNT,
        ZERO_AMOUNT,
        MISSING_DESCRIPTION,
        MISSING_ID,
        REPEATED_ID,
        FOREIGN_CURRENCY
    }
}
