package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.testsupport.TestClock;
import java.time.Clock;
import org.junit.jupiter.api.Test;

/** M-0010: o contrato do bloqueio no adaptador de reserva (Redis fora), e o teto de memória dele. */
class BloqueioEmMemoriaTest extends BloqueioDeLoginContrato {

    private final TestClock relogio = new TestClock();
    private final BloqueioEmMemoria memoria = new BloqueioEmMemoria(relogio, 1000);

    @Override
    BloqueioDeLogin bloqueio() {
        return memoria;
    }

    @Override
    TestClock relogio() {
        return relogio;
    }

    @Override
    BloqueioDeLogin bloqueioCom(Clock outro) {
        return new BloqueioEmMemoria(outro, 1000);
    }

    @Test
    void deve_nao_passar_do_teto_de_chaves_quando_o_atacante_inventa_emails() {
        // prova: a chave vem do atacante e a memória é finita · mata: mapa sem teto
        BloqueioEmMemoria pequeno = new BloqueioEmMemoria(relogio, 3);

        for (int i = 0; i < 50; i++) {
            assertThat(pequeno.reservar(email()).permitida()).isTrue();
        }

        assertThat(pequeno.chaves()).isEqualTo(3);
    }

    @Test
    void deve_manter_quem_foi_usado_por_ultimo_quando_o_teto_e_atingido() {
        // prova: descarta a entrada menos recentemente usada · mata: descartar a recém-usada; recusar chave nova
        BloqueioEmMemoria pequeno = new BloqueioEmMemoria(relogio, 3);
        String alvo = email();
        for (int i = 0; i < 5; i++) {
            pequeno.reservar(alvo);
        }

        for (int i = 0; i < 20; i++) {
            assertThat(pequeno.reservar(email()).permitida()).isTrue();
            assertThat(pequeno.reservar(alvo).permitida()).as("o alvo, usado a cada volta").isFalse();
        }
    }
}
