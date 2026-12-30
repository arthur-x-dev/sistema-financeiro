package com.fintrack.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0046: a moeda é um código ISO 4217 exato, em maiúsculas e com casas decimais definidas. */
class CurrencyCodeTest {

    @ParameterizedTest
    @CsvSource({"BRL, 2", "USD, 2", "TRY, 2", "INR, 2", "JPY, 0", "KWD, 3", "CLF, 4"})
    void deve_dar_as_casas_da_moeda_quando_o_codigo_e_iso_4217(String codigo, int casas) {
        // prova: as casas são as da moeda · mata: 2 fixo para todas
        CurrencyCode moeda = new CurrencyCode(codigo);

        assertThat(moeda.code()).isEqualTo(codigo);
        assertThat(moeda.decimalPlaces()).isEqualTo(casas);
    }

    @ParameterizedTest
    @ValueSource(strings = {"brl", "Brl", "inr", "XXX", "XAU", "ABC", "BR", "BRLL", " BRL", "BRL ", ""})
    void deve_recusar_o_codigo_quando_nao_e_uma_moeda_exata_com_casas_definidas(String codigo) {
        // prova: nada é normalizado, e moeda sem casas não serve · mata: toUpperCase antes de procurar (no locale turco,
        // `inr` viraria outro texto); trim; aceitar XXX e XAU, cujas casas são -1
        assertThatThrownBy(() -> new CurrencyCode(codigo)).isInstanceOf(IllegalArgumentException.class);
    }
}
