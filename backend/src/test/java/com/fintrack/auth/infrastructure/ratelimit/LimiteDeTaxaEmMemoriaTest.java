package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.testsupport.TestClock;
import org.junit.jupiter.api.Test;

/** M-0010: o contrato do limite por IP na reserva em memória (Redis fora), e o teto de chaves dela. */
class LimiteDeTaxaEmMemoriaTest extends LimiteDeTaxaContrato {

    private final TestClock relogio = new TestClock();
    private final LimiteDeTaxaEmMemoria memoria = new LimiteDeTaxaEmMemoria(relogio, 30, 10, 10, 1000);

    @Override
    LimiteDeTaxa limite() {
        return memoria;
    }

    @Override
    TestClock relogio() {
        return relogio;
    }

    @Test
    void deve_nao_passar_do_teto_de_chaves_quando_chegam_muitos_ips() {
        // prova: a memória é finita · mata: mapa sem teto
        LimiteDeTaxaEmMemoria pequeno = new LimiteDeTaxaEmMemoria(relogio, 30, 10, 10, 3);

        for (int i = 0; i < 50; i++) {
            assertThat(pequeno.consumir(Cota.LOGIN_POR_IP, "203.0.113." + i)).isEmpty();
        }

        assertThat(pequeno.chaves()).isEqualTo(3);
    }
}
