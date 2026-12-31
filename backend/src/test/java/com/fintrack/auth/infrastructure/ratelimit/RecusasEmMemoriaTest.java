package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.testsupport.TestClock;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0068: a cota de 60 recusas por minuto e por IP, na reserva em memória. */
@Tag("seguranca")
class RecusasEmMemoriaTest {

    private static final String IP = "203.0.113.7";

    private final TestClock relogio = new TestClock();
    private final RecusasEmMemoria cota = new RecusasEmMemoria(relogio, 100);

    private void recusas(String ip, int quantas) {
        for (int i = 0; i < quantas; i++) {
            cota.contar(ip);
        }
    }

    @Test
    void deve_barrar_so_depois_da_sexagesima_recusa() {
        // prova: o teto é 60 · mata: 59 ou 61; janela de uma hora (Retry-After de um minuto)
        recusas(IP, 59);
        assertThatCode(() -> cota.exigir(IP)).doesNotThrowAnyException();

        cota.contar(IP);

        LimiteExcedidoException barrado = catchThrowableOfType(LimiteExcedidoException.class, () -> cota.exigir(IP));
        assertThat(barrado.retryAfter()).isBetween(Duration.ofMillis(1), Duration.ofSeconds(1));
        assertThatCode(() -> cota.exigir("203.0.113.8")).doesNotThrowAnyException();
    }

    @Test
    void deve_consultar_sem_gastar() {
        // prova: passo 2 não conta nada: só a recusa conta · mata: exigir que consome ficha
        recusas(IP, 59);

        for (int i = 0; i < 1_000; i++) {
            cota.exigir(IP);
        }
    }

    @Test
    void deve_repor_com_o_tempo_e_nao_estourar_no_balde_vazio() {
        // prova: reposição pelo relógio da aplicação; contar além do teto não lança nem endivida · mata: cota que nunca
        // volta; contar que lança 429; recusas além do teto alongando o bloqueio
        recusas(IP, 200);

        relogio.avancar(Duration.ofSeconds(2));

        assertThatCode(() -> cota.exigir(IP)).doesNotThrowAnyException();
    }
}
