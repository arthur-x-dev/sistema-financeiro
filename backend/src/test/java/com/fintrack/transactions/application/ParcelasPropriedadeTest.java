package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ABERTURA;
import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.TestClock;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.domain.Direction;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Tag;

/** M-0055: a soma, a ordem das datas e o saldo, da criação até a última efetivação. */
@Tag("propriedade")
class ParcelasPropriedadeTest {

    @Provide
    Arbitrary<String> fusos() {
        return Arbitraries.of("America/Sao_Paulo", "America/New_York", "Asia/Tokyo", "Pacific/Kiritimati",
                "Pacific/Pago_Pago", "Australia/Lord_Howe", "Etc/UTC");
    }

    @Property
    void deve_somar_o_total_uma_parcela_por_mes_e_entrar_no_saldo_so_no_dia(
            @ForAll @LongRange(min = 48, max = 1_000_000_000L) long centavos,
            @ForAll @IntRange(min = 2, max = 48) int n,
            @ForAll @IntRange(min = -900, max = 900) int deslocamento,
            @ForAll @IntRange(min = 0, max = 23) int hora,
            @ForAll("fusos") String fuso) {
        // prova: soma exata, sobra na primeira, meses seguidos no fuso e o saldo · mata: arredondar; pular ou repetir
        // mês; encurtar o dia das seguintes; saldo com pendente; job que efetiva duas vezes ou esquece uma
        LivroDeTeste livro = new LivroDeTeste();
        livro.fuso = fuso;
        TestClock relogio = new TestClock();
        TransactionService servico = livro.servico(relogio);
        ZoneId zona = ZoneId.of(fuso);
        LocalDate hoje = LocalDate.ofInstant(TestClock.INICIO, zona);
        ZonedDateTime comeco = hoje.plusDays(deslocamento).atTime(LocalTime.of(hora, 15)).atZone(zona);
        Money total = new Money(BigDecimal.valueOf(centavos, 2), new CurrencyCode("BRL"));

        servico.create(new CreateTransaction.Command(ANA, MENOR, total, Direction.DEBIT, comeco.toInstant(), "Teste",
                null, null, null, false, List.of(), n, null, "203.0.113.7"));

        List<Transaction> parcelas = livro.linhas.values().stream()
                .sorted(Comparator.comparing((Transaction t) -> t.installment().number())).toList();
        assertThat(parcelas).hasSize(n);
        assertThat(parcelas.stream().map(t -> t.amount().amount()).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(total.amount());
        assertThat(parcelas).extracting(t -> t.amount()).containsExactlyElementsOf(total.split(n));
        for (int i = 0; i < n; i++) {
            LocalDate dia = LocalDate.ofInstant(parcelas.get(i).bookedAt(), zona);
            YearMonth mes = YearMonth.from(comeco).plusMonths(i);
            assertThat(dia).isEqualTo(mes.atDay(Math.min(comeco.getDayOfMonth(), mes.lengthOfMonth())));
            assertThat(parcelas.get(i).status()).isEqualTo(
                    dia.isAfter(hoje) ? Transaction.Status.PENDING : Transaction.Status.POSTED);
        }
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(livro.esperado(MENOR));

        relogio.avancar(Duration.ofDays(366L * 8));
        int pendentes = (int) parcelas.stream().filter(t -> t.status() == Transaction.Status.PENDING).count();

        assertThat(servico.postDue()).isEqualTo(pendentes);
        assertThat(servico.postDue()).isZero();
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(ABERTURA.subtract(total.amount()));
    }
}
