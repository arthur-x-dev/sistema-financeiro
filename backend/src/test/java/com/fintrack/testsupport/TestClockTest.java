package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class TestClockTest {

    @Test
    void deve_comecar_em_2026_01_15_meio_dia_utc_quando_criado() {
        // quando
        TestClock relogio = new TestClock();

        // então
        assertThat(relogio.instant()).isEqualTo(Instant.parse("2026-01-15T12:00:00Z"));
        assertThat(relogio.getZone()).isEqualTo(ZoneOffset.UTC);
    }

    @Test
    void deve_avancar_um_milissegundo_a_cada_leitura_quando_le_o_instante() {
        // dado
        TestClock relogio = new TestClock();

        // quando
        Instant primeira = relogio.instant();
        Instant segunda = relogio.instant();
        long milis = relogio.millis();

        // então
        assertThat(Duration.between(primeira, segunda)).isEqualTo(Duration.ofMillis(1));
        assertThat(milis).isEqualTo(segunda.plusMillis(1).toEpochMilli());
    }

    @Test
    void deve_somar_o_salto_ao_instante_corrente_quando_avanca() {
        // dado
        TestClock relogio = new TestClock();

        // quando
        relogio.avancar(Duration.ofDays(30));

        // então
        assertThat(relogio.instant()).isEqualTo(TestClock.INICIO.plus(Duration.ofDays(30)));
    }

    @Test
    void deve_recusar_salto_negativo_quando_avanca_para_tras() {
        // dado
        TestClock relogio = new TestClock();

        // quando e então
        assertThatThrownBy(() -> relogio.avancar(Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
        assertThat(relogio.instant()).isEqualTo(TestClock.INICIO);
    }

    @Test
    void deve_compartilhar_o_tempo_e_trocar_so_a_zona_quando_usa_with_zone() {
        // dado
        TestClock relogio = new TestClock();
        Clock saoPaulo = relogio.withZone(ZoneId.of("America/Sao_Paulo"));

        // quando
        relogio.avancar(Duration.ofHours(1));

        // então
        assertThat(saoPaulo.getZone()).isEqualTo(ZoneId.of("America/Sao_Paulo"));
        assertThat(saoPaulo.instant()).isEqualTo(TestClock.INICIO.plus(Duration.ofHours(1)));
    }
}
