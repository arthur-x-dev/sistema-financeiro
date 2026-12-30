package com.fintrack.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0046: {@code Money} guarda o valor nas casas da moeda, não arredonda sozinho e não mistura moedas. */
class MoneyTest {

    private static List<String> valores(List<Money> parcelas) {
        return parcelas.stream().map(p -> p.amount().toPlainString()).toList();
    }

    // ---- escala ---------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"10, BRL, 10.00", "10.5, BRL, 10.50", "10, JPY, 10", "10, KWD, 10.000", "-0.5, BRL, -0.50",
        "0, BRL, 0.00", "1E+3, JPY, 1000"})
    void deve_guardar_nas_casas_da_moeda_quando_o_valor_tem_menos_casas(String entra, String moeda, String fica) {
        // prova: a escala é a da moeda, e saldo pode ser negativo · mata: guardar a escala recebida; 2 casas fixas;
        // recusar negativo
        assertThat(Money.of(entra, moeda).amount().toPlainString()).isEqualTo(fica);
    }

    @ParameterizedTest
    @CsvSource({"10.0000, BRL, 10.00", "10.5000, BRL, 10.50", "1000.0000, JPY, 1000", "1.5000, KWD, 1.500"})
    void deve_aceitar_zeros_a_direita_quando_o_valor_vem_na_escala_do_banco(String entra, String moeda, String fica) {
        // prova: o NUMERIC(19,4) volta com 4 casas · mata: comparar `scale()` com as casas em vez do valor
        Money lido = new Money(new BigDecimal(entra), new CurrencyCode(moeda));

        assertThat(lido.amount().toPlainString()).isEqualTo(fica);
    }

    @Test
    void deve_ser_igual_quando_o_valor_e_o_mesmo_escrito_de_outro_jeito() {
        // prova: a igualdade não depende de como o valor foi escrito · mata: record sem normalizar a escala
        assertThat(Money.of("10", "BRL")).isEqualTo(Money.of("10.00", "BRL")).hasSameHashCodeAs(Money.of("10.0", "BRL"));
        assertThat(Money.of("10.00", "BRL")).isNotEqualTo(Money.of("10.00", "USD"));
    }

    @ParameterizedTest
    @CsvSource({"10.001, BRL", "10.005, BRL", "-0.001, BRL", "0.5, JPY", "1.0001, KWD"})
    void deve_recusar_a_casa_a_mais_em_vez_de_arredondar(String valor, String moeda) {
        // prova: entrada estrita · mata: setScale com HALF_EVEN ou DOWN no construtor
        assertThatThrownBy(() -> Money.of(valor, moeda)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_aceitar_mais_de_12_digitos_quando_o_valor_nao_vem_do_json() {
        // prova: o teto de 12 dígitos é da entrada, e um saldo pode passar dele · mata: o teto no construtor
        assertThat(Money.of("999999999999.99", "BRL").add(Money.of("0.01", "BRL")))
                .isEqualTo(Money.of("1000000000000.00", "BRL"));
    }

    @Test
    void deve_recusar_nulo_quando_falta_o_valor_ou_a_moeda() {
        // prova: não existe dinheiro sem valor ou sem moeda · mata: aceitar nulo e falhar só no uso
        assertThatThrownBy(() -> new Money(null, new CurrencyCode("BRL"))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Money(new BigDecimal("1"), null)).isInstanceOf(NullPointerException.class);
    }

    // ---- soma e subtração -----------------------------------------------------------------------------------

    @Test
    void deve_somar_e_subtrair_quando_a_moeda_e_a_mesma() {
        // prova: as duas operações, na ordem certa · mata: subtrair invertido; somar no lugar de subtrair
        Money dez = Money.of("10.00", "BRL");
        Money tres = Money.of("3.50", "BRL");

        assertThat(dez.add(tres)).isEqualTo(Money.of("13.50", "BRL"));
        assertThat(dez.subtract(tres)).isEqualTo(Money.of("6.50", "BRL"));
        assertThat(tres.subtract(dez)).isEqualTo(Money.of("-6.50", "BRL"));
        assertThat(dez).isEqualTo(Money.of("10.00", "BRL"));
    }

    @Test
    void deve_lancar_quando_soma_ou_subtrai_moedas_diferentes() {
        // prova: dinheiro nunca se soma entre moedas · mata: conferência só na soma; conferência ausente
        Money real = Money.of("1.00", "BRL");
        Money dolar = Money.of("1.00", "USD");

        assertThatThrownBy(() -> real.add(dolar)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> real.subtract(dolar)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- arredondamento -------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"10.125, BRL, 10.12", "10.135, BRL, 10.14", "-10.125, BRL, -10.12", "10.1251, BRL, 10.13",
        "2.5, JPY, 2", "3.5, JPY, 4", "1.0005, KWD, 1.000", "10, BRL, 10.00"})
    void deve_arredondar_half_even_quando_se_pede_o_arredondamento(String entra, String moeda, String sai) {
        // prova: o arredondamento é operação à parte e é HALF_EVEN · mata: HALF_UP, HALF_DOWN, DOWN
        assertThat(Money.rounded(new BigDecimal(entra), new CurrencyCode(moeda))).isEqualTo(Money.of(sai, moeda));
    }

    // ---- parcelas -------------------------------------------------------------------------------------------

    @Test
    void deve_por_a_sobra_na_primeira_parcela_quando_divide_100_reais_em_3() {
        // prova: o exemplo do aceite · mata: sobra na última; HALF_EVEN por parcela (soma 99,99)
        assertThat(valores(Money.of("100.00", "BRL").split(3))).containsExactly("33.34", "33.33", "33.33");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "0.05   |BRL|3|0.03,0.01,0.01",
        "0.02   |BRL|3|0.02,0.00,0.00",
        "200.00 |BRL|3|66.68,66.66,66.66",
        "100    |JPY|3|34,33,33",
        "1.000  |KWD|3|0.334,0.333,0.333",
        "-100.00|BRL|3|-33.34,-33.33,-33.33",
        "-0.02  |BRL|3|-0.02,0.00,0.00",
        "0      |BRL|2|0.00,0.00",
        "7.25   |BRL|1|7.25"})
    void deve_dividir_na_menor_unidade_da_moeda_com_a_sobra_inteira_na_primeira(String total, String moeda, int n,
            String esperado) {
        // prova: a menor unidade é a da moeda, a sobra vai inteira na primeira e o negativo é o espelho do positivo ·
        // mata: centavo fixo (JPY, KWD); sobra distribuída uma a uma; CEILING ou FLOOR no negativo
        assertThat(valores(Money.of(total, moeda).split(n))).containsExactly(esperado.split(","));
    }

    @Test
    void deve_aceitar_de_1_a_48_parcelas() {
        // prova: os dois limites valem · mata: `< 48`; `> 1`
        assertThat(Money.of("48.00", "BRL").split(1)).hasSize(1);
        assertThat(Money.of("48.00", "BRL").split(48)).hasSize(48).containsOnly(Money.of("1.00", "BRL"));
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 49, Integer.MAX_VALUE})
    void deve_recusar_o_numero_de_parcelas_quando_sai_de_1_a_48(int n) {
        // prova: fora da faixa é recusa, não lista vazia nem estouro · mata: sem teto; devolver lista vazia no zero
        assertThatThrownBy(() -> Money.of("100.00", "BRL").split(n)).isInstanceOf(IllegalArgumentException.class);
    }
}
