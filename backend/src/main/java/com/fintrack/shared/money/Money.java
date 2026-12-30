package com.fintrack.shared.money;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Dinheiro nas casas da moeda. Nunca arredonda sozinho (só em {@link #rounded}) nem mistura moedas. Pode ser negativo.
 */
public record Money(
        // o esquema descreve a forma JSON (texto), que não é a dos componentes do record
        @Schema(implementation = String.class, requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amount,
        @Schema(implementation = String.class, requiredMode = Schema.RequiredMode.REQUIRED) CurrencyCode currency) {

    private static final int MAXIMO_DE_PARCELAS = 48;

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        // sem modo de arredondamento: tira ou põe zeros, e lança se um dígito se perderia
        try {
            amount = amount.setScale(currency.decimalPlaces());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("casas decimais a mais para " + currency.code(), e);
        }
    }

    public static Money of(String amount, String currency) {
        return new Money(new BigDecimal(amount), new CurrencyCode(currency));
    }

    public static Money rounded(BigDecimal amount, CurrencyCode currency) {
        return new Money(amount.setScale(currency.decimalPlaces(), RoundingMode.HALF_EVEN), currency);
    }

    public Money add(Money other) {
        exigirMesmaMoeda(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money subtract(Money other) {
        exigirMesmaMoeda(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    /** De 1 a 48 parcelas: as de 2 em diante truncadas na menor unidade, e a primeira com a sobra inteira. */
    public List<Money> split(int parts) {
        if (parts < 1 || parts > MAXIMO_DE_PARCELAS) {
            throw new IllegalArgumentException("parcelas fora do intervalo de 1 a " + MAXIMO_DE_PARCELAS + ": " + parts);
        }
        // DOWN trunca em direção a zero: o negativo sai como o espelho do positivo
        BigDecimal parcela = amount.divide(BigDecimal.valueOf(parts), currency.decimalPlaces(), RoundingMode.DOWN);
        BigDecimal primeira = amount.subtract(parcela.multiply(BigDecimal.valueOf(parts - 1L)));
        List<Money> parcelas = new ArrayList<>(parts);
        parcelas.add(new Money(primeira, currency));
        parcelas.addAll(Collections.nCopies(parts - 1, new Money(parcela, currency)));
        return List.copyOf(parcelas);
    }

    private void exigirMesmaMoeda(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("moedas diferentes: " + currency.code() + " e " + other.currency.code());
        }
    }
}
