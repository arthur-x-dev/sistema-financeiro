package com.fintrack.integrations.infrastructure.statement;

import com.fintrack.integrations.domain.statement.LineError;

/** Desvio interno do leitor: a linha em curso vira um {@link LineError}. Sem texto nem pilha. */
final class LinhaRecusada extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final LineError.Code code;

    LinhaRecusada(LineError.Code code) {
        super(null, null, false, false);
        this.code = code;
    }

    LineError.Code code() {
        return code;
    }
}
