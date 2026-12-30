package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** M-0037 (reforço da M-0011): a fila de envio é limitada; cheia, recusa. */
class FilaDeEnvioTest {

    /** 2 threads e 100 na fila (M-0011). */
    private static final int CABEM = 102;

    @Test
    void deve_recusar_sem_rodar_na_thread_de_quem_pede_quando_as_threads_e_a_fila_estao_cheias() throws Exception {
        // prova: cheia, recusa · mata: CallerRunsPolicy (o pedido ficaria preso ao SMTP e o tempo diria que a conta
        // existe); fila sem limite; descarte silencioso
        FilaDeEnvio fila = new FilaDeEnvio();
        CountDownLatch solta = new CountDownLatch(1);
        CountDownLatch rodaram = new CountDownLatch(CABEM);
        AtomicBoolean aExcedenteRodou = new AtomicBoolean();
        try {
            for (int i = 0; i < CABEM; i++) {
                fila.enfileirar(() -> {
                    esperar(solta);
                    rodaram.countDown();
                });
            }

            assertThatThrownBy(() -> fila.enfileirar(() -> aExcedenteRodou.set(true)))
                    .isInstanceOf(RejectedExecutionException.class);
            assertThat(aExcedenteRodou).isFalse();

            solta.countDown();
            // antes do destroy, que descarta o que ainda está na fila
            assertThat(rodaram.await(10, TimeUnit.SECONDS)).as("as aceitas rodam").isTrue();
            assertThat(aExcedenteRodou).isFalse();
        } finally {
            solta.countDown();
            fila.destroy();
        }
    }

    private static void esperar(CountDownLatch trava) {
        try {
            // com teto: se a excedente rodar nesta thread, o teste falha em vez de travar
            trava.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
