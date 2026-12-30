package com.fintrack.shared.money;

import java.util.Currency;
import java.util.Objects;

/** Código ISO 4217 exato, sem normalizar o texto, de moeda com casas decimais definidas. */
public record CurrencyCode(String code) {

    public CurrencyCode {
        Objects.requireNonNull(code, "code");
        // XXX, XAU e afins têm -1 casas: não há menor unidade em que guardar o valor
        if (Currency.getInstance(code).getDefaultFractionDigits() < 0) {
            throw new IllegalArgumentException("moeda sem casas decimais definidas: " + code);
        }
    }

    public int decimalPlaces() {
        return Currency.getInstance(code).getDefaultFractionDigits();
    }
}
