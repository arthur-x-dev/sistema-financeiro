package com.fintrack.integrations.domain;

import java.util.regex.Pattern;

/** Id de um conector. Vira trecho de rota e nome de variável: só minúsculas ASCII, dígitos e hífen. */
public record ProviderId(String value) {

    private static final Pattern FORMATO = Pattern.compile("[a-z][a-z0-9-]{1,30}");

    public ProviderId {
        if (value == null || !FORMATO.matcher(value).matches()) {
            throw new IllegalArgumentException("id de provedor fora do formato");
        }
    }
}
