package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.Test;

/** Exemplo de teste assíncrono com Awaitility (e prova do contrato de {@link Awaits}). */
class AwaitsTest {

    @Test
    void deve_esperar_o_resultado_assincrono_sem_sleep_quando_a_condicao_vira_verdadeira() {
        // dado
        AtomicBoolean pronto = new AtomicBoolean(false);
        CompletableFuture.runAsync(() -> pronto.set(true));

        // quando e então
        Awaits.PADRAO.untilTrue(pronto);
    }

    @Test
    void deve_declarar_limite_de_10_segundos_e_sondagem_de_50_milissegundos() {
        assertThat(Awaits.LIMITE_PADRAO).isEqualTo(Duration.ofSeconds(10));
        assertThat(Awaits.SONDAGEM).isEqualTo(Duration.ofMillis(50));
    }

    @Test
    void deve_sondar_a_cada_50_milissegundos_quando_a_condicao_precisa_de_cinco_leituras() {
        // dado
        AtomicInteger leituras = new AtomicInteger();

        // quando
        long inicio = System.nanoTime();
        Awaits.PADRAO.until(() -> leituras.incrementAndGet() >= 5);
        Duration gasto = Duration.ofNanos(System.nanoTime() - inicio);

        // então: 5 leituras com 50 ms entre elas levam >= 200 ms; folga larga para o teto
        assertThat(gasto).isGreaterThanOrEqualTo(Duration.ofMillis(200)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void deve_falhar_com_timeout_quando_a_condicao_nunca_se_cumpre_dentro_do_limite() {
        assertThatThrownBy(() -> Awaits.com(Duration.ofMillis(300)).until(() -> false))
                .isInstanceOf(ConditionTimeoutException.class);
    }
}
