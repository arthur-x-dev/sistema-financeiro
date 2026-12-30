package com.fintrack.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** M-0056, ADR-0002 4.1: a próxima ocorrência é sempre posterior, e dia 31 cai no último dia do mês. */
class RecorrenciaPropriedadeTest {

    @Property
    void a_sequencia_anda_um_periodo_por_vez_sem_perder_o_dia(@ForAll Frequency frequencia,
            @ForAll @IntRange(min = 0, max = 80_000) int dia) {
        // prova: para qualquer primeira data, a k-ésima é a primeira mais k períodos · mata: dia que «gruda» no menor;
        // período pulado ou repetido; data que não avança
        LocalDate primeira = LocalDate.of(1900, 1, 1).plusDays(dia);
        Schedule agenda = Schedule.of(frequencia, primeira);
        LocalDate atual = primeira;
        for (int k = 1; k <= 60; k++) {
            LocalDate proxima = agenda.after(atual);
            assertThat(proxima).isAfter(atual);
            switch (frequencia) {
                case WEEKLY -> assertThat(proxima).isEqualTo(primeira.plusDays(7L * k));
                case MONTHLY -> {
                    YearMonth mes = YearMonth.from(primeira).plusMonths(k);
                    assertThat(proxima)
                            .isEqualTo(mes.atDay(Math.min(primeira.getDayOfMonth(), mes.lengthOfMonth())));
                }
                case YEARLY -> {
                    YearMonth mes = YearMonth.from(primeira).plusYears(k);
                    assertThat(proxima)
                            .isEqualTo(mes.atDay(Math.min(primeira.getDayOfMonth(), mes.lengthOfMonth())));
                }
            }
            atual = proxima;
        }
    }
}
