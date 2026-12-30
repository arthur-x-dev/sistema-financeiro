package com.fintrack.shared.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * M-0061: 5 tentativas ao todo, 1 s dobrando até 30 s, com jitter de 25% (ADR-0001 seção 5). O sorteio vai de 0 a 1000,
 * porque a R7 não aceita {@code double} em {@code shared}.
 */
class RetryDelaysTest {

    @Test
    void deve_tentar_5_vezes_ao_todo() {
        // prova: a primeira e 4 repetições · mata: 5 repetições; 3 tentativas do padrão do Spring
        assertThat(RetryDelays.ATTEMPTS).isEqualTo(5);
    }

    @ParameterizedTest
    @CsvSource({"1, 1000", "2, 2000", "3, 4000", "4, 8000", "6, 30000", "40, 30000"})
    void deve_dobrar_a_espera_ate_30_segundos(int repeticao, long milis) {
        // prova: 1 s ×2 com teto · mata: espera fixa; fator 3; sem teto; estouro na repetição alta
        assertThat(RetryDelays.delay(repeticao, 500)).isEqualTo(Duration.ofMillis(milis));
    }

    @Test
    void deve_espalhar_a_espera_em_25_por_cento_sem_passar_do_teto() {
        // prova: há jitter · mata: sorteio ignorado; jitter somado depois do teto
        assertThat(RetryDelays.delay(1, 0)).isEqualTo(Duration.ofMillis(750));
        assertThat(RetryDelays.delay(1, 1000)).isEqualTo(Duration.ofMillis(1250));
        assertThat(RetryDelays.delay(9, 1000)).isEqualTo(Duration.ofSeconds(30));
        assertThat(RetryDelays.delay(9, 0)).isLessThanOrEqualTo(Duration.ofSeconds(30))
                .isGreaterThanOrEqualTo(Duration.ofMillis(22_500));
    }
}
