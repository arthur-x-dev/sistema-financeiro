package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.testsupport.TestClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

/** M-0010: o bloqueio composto com o Redis fora (o Redis é um mock que só falha; a memória é a de verdade). */
@Tag("seguranca")
class BloqueioComReservaTest {

    @Test
    void deve_zerar_a_contagem_em_memoria_quando_o_login_vale_com_o_redis_fora() {
        // prova: «o login certo zera» também durante a queda · mata: liberar só no Redis
        BloqueioDeLogin fora = mock(BloqueioDeLogin.class);
        when(fora.reservar(anyString())).thenThrow(new RedisConnectionFailureException("fora"));
        doThrow(new RedisConnectionFailureException("fora")).when(fora).liberar(anyString());
        BloqueioDeLogin bloqueio = new BloqueioComReserva(fora, new BloqueioEmMemoria(new TestClock(), 10),
                new QuedaParaMemoria(new SimpleMeterRegistry()));
        String email = "test-queda@exemplo.com";
        for (int i = 0; i < 4; i++) {
            assertThat(bloqueio.reservar(email).permitida()).isTrue();
        }

        bloqueio.liberar(email);

        for (int i = 1; i <= 5; i++) {
            Reserva r = bloqueio.reservar(email);
            assertThat(r.permitida()).as("tentativa %d depois do login certo", i).isTrue();
            assertThat(r.bloqueiaSeFalhar()).as("tentativa %d depois do login certo", i).isEqualTo(i == 5);
        }
        assertThat(bloqueio.reservar(email).permitida()).isFalse();
    }
}
