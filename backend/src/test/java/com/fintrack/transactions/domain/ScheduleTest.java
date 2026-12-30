package com.fintrack.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0056: as datas de uma recorrência, sempre a partir da primeira. */
class ScheduleTest {

    private static List<String> sequencia(Frequency frequencia, String primeira, int quantas) {
        Schedule agenda = Schedule.of(frequencia, LocalDate.parse(primeira));
        List<String> datas = new ArrayList<>();
        LocalDate atual = LocalDate.parse(primeira);
        for (int i = 0; i < quantas; i++) {
            atual = agenda.after(atual);
            datas.add(atual.toString());
        }
        return datas;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        // prova: semana de sete dias, através de mês e ano · mata: somar 6 ou 8; semana presa no mês
        "WEEKLY|2026-12-24|2026-12-31 2027-01-07 2027-01-14",
        // prova: o dia 31 cai no último dia e volta · mata: somar o mês à anterior (fica em 28); 30 dias
        "MONTHLY|2026-01-31|2026-02-28 2026-03-31 2026-04-30 2026-05-31",
        "MONTHLY|2028-01-30|2028-02-29 2028-03-30 2028-04-30",
        // prova: começar num mês curto não vira «último dia» · mata: tratar o fim do mês como âncora
        "MONTHLY|2026-04-30|2026-05-30 2026-06-30 2026-07-30",
        "MONTHLY|2026-11-15|2026-12-15 2027-01-15 2027-02-15",
        // prova: 29 de fevereiro volta no bissexto seguinte · mata: somar o ano à anterior; 365 dias
        "YEARLY|2028-02-29|2029-02-28 2030-02-28 2031-02-28 2032-02-29",
        // prova: 28 de fevereiro continua 28 · mata: fim de fevereiro como âncora
        "YEARLY|2027-02-28|2028-02-28 2029-02-28",
        // prova: 2100 não é bissexto · mata: bissexto a cada quatro anos
        "YEARLY|2096-02-29|2097-02-28 2098-02-28 2099-02-28 2100-02-28"})
    void deve_seguir_a_frequencia_a_partir_da_primeira_data(Frequency frequencia, String primeira, String esperadas) {
        assertThat(sequencia(frequencia, primeira, esperadas.split(" ").length))
                .containsExactly(esperadas.split(" "));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "WEEKLY|2026-01-31|FREQ=WEEKLY",
        "MONTHLY|2026-01-31|FREQ=MONTHLY;BYMONTHDAY=31",
        "YEARLY|2028-02-29|FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29"})
    void deve_gravar_a_ancora_na_rrule_e_le_la_de_volta(Frequency frequencia, String primeira, String rrule) {
        // prova: o que vai para a coluna é a mesma regra na volta · mata: mês e dia trocados; âncora fora do texto ou
        // perdida na leitura
        Schedule agenda = Schedule.of(frequencia, LocalDate.parse(primeira));

        assertThat(agenda.rrule()).isEqualTo(rrule);
        assertThat(Schedule.parse(rrule)).isEqualTo(agenda);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "FREQ=DAILY", "freq=weekly", "FREQ=WEEKLY;INTERVAL=2",
        "FREQ=MONTHLY;BYMONTHDAY=-1", "FREQ=MONTHLY;BYMONTHDAY=31;COUNT=2", "BYMONTHDAY=1;FREQ=MONTHLY"})
    void deve_recusar_a_regra_que_nao_e_nossa(String rrule) {
        // prova: parte desconhecida não é ignorada · mata: casar só o começo do texto (INTERVAL=2 viraria toda semana)
        assertThatThrownBy(() -> Schedule.parse(rrule)).isInstanceOf(IllegalArgumentException.class);
    }
}
