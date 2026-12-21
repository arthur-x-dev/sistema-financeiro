package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.TestClock;
import java.time.Clock;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * O outro lado de {@code ClockUnicoIT}: SEM o {@link TestClock}, a aplicação tem o seu bean {@link Clock} (R9: o
 * único lugar que lê o relógio do sistema), em UTC. O fuso do runner é Asia/Kathmandu, então um
 * {@code Clock.systemDefaultZone()} aparece aqui.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"management.server.port=0",
        ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("dev")
@Import(Containers.class)
class ClockDeProducaoIT {

    @Autowired
    ApplicationContext contexto;

    @Test
    void deve_ter_um_unico_clock_em_utc_e_do_sistema_quando_nao_ha_relogio_de_teste() {
        // quando
        var clocks = contexto.getBeansOfType(Clock.class);

        // então
        assertThat(clocks).hasSize(1);
        Clock clock = clocks.values().iterator().next();
        assertThat(clock).isNotInstanceOf(TestClock.class);
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(Math.abs(clock.millis() - System.currentTimeMillis())).isLessThan(60_000L);
    }
}
