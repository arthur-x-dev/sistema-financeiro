package com.fintrack.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

/**
 * M-0046, ADR-0002 4.1: as propriedades de {@code Money} e das parcelas. O valor nasce na menor unidade da moeda, até o
 * limite de 12 dígitos inteiros da entrada. A ida e volta pelo JSON mora no {@code DinheiroWebTest}, que tem o
 * conversor da aplicação.
 */
@Tag("propriedade")
class MoneyPropriedadeTest {

    private static final long TETO = 99_999_999_999_999L;

    @Provide
    Arbitrary<CurrencyCode> moedas() {
        return Arbitraries.of("BRL", "USD", "JPY", "KWD", "CLF").map(CurrencyCode::new);
    }

    private static Money dinheiro(long unidades, CurrencyCode moeda) {
        return new Money(BigDecimal.valueOf(unidades, moeda.decimalPlaces()), moeda);
    }

    private static long unidades(Money m) {
        return m.amount().movePointRight(m.currency().decimalPlaces()).longValueExact();
    }

    @Property
    void deve_somar_de_forma_comutativa_e_associativa(@ForAll("moedas") CurrencyCode moeda,
            @ForAll @LongRange(min = -TETO, max = TETO) long a, @ForAll @LongRange(min = -TETO, max = TETO) long b,
            @ForAll @LongRange(min = -TETO, max = TETO) long c) {
        // prova: a ordem das somas não muda o saldo · mata: resultado que perde casa ou usa a moeda de um só lado
        Money x = dinheiro(a, moeda);
        Money y = dinheiro(b, moeda);
        Money z = dinheiro(c, moeda);

        assertThat(x.add(y)).isEqualTo(y.add(x));
        assertThat(x.add(y).add(z)).isEqualTo(x.add(y.add(z)));
        assertThat(unidades(x.add(y))).isEqualTo(a + b);
    }

    @Property
    void deve_voltar_ao_valor_quando_soma_e_subtrai_o_mesmo(@ForAll("moedas") CurrencyCode moeda,
            @ForAll @LongRange(min = -TETO, max = TETO) long a, @ForAll @LongRange(min = -TETO, max = TETO) long b) {
        // prova: a + b - b = a · mata: subtract que soma ou que inverte os operandos
        Money x = dinheiro(a, moeda);
        Money y = dinheiro(b, moeda);

        assertThat(x.add(y).subtract(y)).isEqualTo(x);
    }

    @Property
    void deve_lancar_quando_as_moedas_diferem(@ForAll("moedas") CurrencyCode uma, @ForAll("moedas") CurrencyCode outra,
            @ForAll @LongRange(min = -TETO, max = TETO) long a) {
        // prova: par de moedas diferentes nunca soma, mesmo com as mesmas casas · mata: comparar só as casas decimais
        net.jqwik.api.Assume.that(!uma.equals(outra));
        Money x = dinheiro(a, uma);
        Money y = dinheiro(a, outra);

        assertThatThrownBy(() -> x.add(y)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> x.subtract(y)).isInstanceOf(IllegalArgumentException.class);
    }

    @Property
    void deve_arredondar_o_empate_para_o_par(@ForAll("moedas") CurrencyCode moeda,
            @ForAll @LongRange(min = -TETO, max = TETO) long a) {
        // prova: HALF_EVEN no empate, para qualquer valor · mata: HALF_UP, HALF_DOWN, DOWN
        BigDecimal empate = BigDecimal.valueOf(a * 10 + (a < 0 ? -5 : 5), moeda.decimalPlaces() + 1);

        long saiu = unidades(Money.rounded(empate, moeda));

        assertThat(saiu % 2).isZero();
        assertThat(Math.abs(saiu - a)).isLessThanOrEqualTo(1);
    }

    @Property
    void deve_dividir_sem_perder_nem_criar_dinheiro(@ForAll("moedas") CurrencyCode moeda,
            @ForAll @LongRange(min = 1, max = TETO) long total, @ForAll @IntRange(min = 1, max = 48) int n) {
        // prova: soma = total; parcelas 2..n iguais; primeira - demais em [0, n-1] unidades mínimas; casas da moeda ·
        // mata: sobra perdida; sobra na última; parcela com casa a mais
        Money inteiro = dinheiro(total, moeda);

        List<Money> parcelas = inteiro.split(n);

        assertThat(parcelas).hasSize(n);
        assertThat(parcelas.stream().reduce(Money::add)).contains(inteiro);
        assertThat(parcelas).allSatisfy(p -> assertThat(p.amount().scale()).isEqualTo(moeda.decimalPlaces()));
        if (n > 1) {
            assertThat(parcelas.subList(1, n)).containsOnly(parcelas.get(1));
            assertThat(unidades(parcelas.getFirst()) - unidades(parcelas.get(1))).isBetween(0L, n - 1L);
        }
    }

    @Property
    void deve_dividir_o_negativo_como_o_espelho_do_positivo(@ForAll("moedas") CurrencyCode moeda,
            @ForAll @LongRange(min = 1, max = TETO) long total, @ForAll @IntRange(min = 1, max = 48) int n) {
        // prova: a regra vale para os dois sinais · mata: FLOOR ou CEILING na divisão
        List<Money> espelho = dinheiro(total, moeda).split(n).stream()
                .map(p -> dinheiro(-unidades(p), moeda)).toList();

        assertThat(dinheiro(-total, moeda).split(n)).isEqualTo(espelho);
    }
}
