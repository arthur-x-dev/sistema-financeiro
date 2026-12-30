package com.fintrack.integrations.domain.port;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.util.regex.Pattern;

/** Conta no modelo único. O final e o saldo podem faltar; a dívida do cartão é saldo negativo. */
public record ExternalAccount(String externalId, Type type, String name, String lastFour, CurrencyCode currency,
        Money balance) {

    /** Só os quatro últimos dígitos: o número inteiro da conta ou do cartão não entra. */
    private static final Pattern FINAL = Pattern.compile("[0-9]{4}");

    public enum Type {
        CHECKING,
        SAVINGS,
        CREDIT_CARD,
        INVESTMENT,
        OTHER
    }

    public ExternalAccount {
        if (lastFour != null && !FINAL.matcher(lastFour).matches()) {
            throw new IllegalArgumentException("final de conta sem quatro digitos");
        }
        if (balance != null && !balance.currency().equals(currency)) {
            throw new IllegalArgumentException("saldo em moeda diferente da conta");
        }
    }

    /** Sem nome, final nem saldo: são dado da pessoa. */
    @Override
    public String toString() {
        return "ExternalAccount[externalId=" + externalId + ", type=" + type + ", currency=" + currency + "]";
    }
}
