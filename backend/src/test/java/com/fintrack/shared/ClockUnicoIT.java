package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.TestClock;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** ADR-0002 seção 7: "todo código de produção recebe java.time.Clock (bean único)"; em teste, o {@link TestClock}. */
@IntegrationTest
class ClockUnicoIT {

    @Autowired
    ApplicationContext contexto;

    @Test
    void deve_ter_um_unico_bean_clock_e_ele_ser_o_test_clock_quando_o_contexto_de_teste_sobe() {
        // quando
        var clocks = contexto.getBeansOfType(Clock.class);

        // então
        assertThat(clocks).hasSize(1);
        assertThat(clocks.values()).first().isInstanceOf(TestClock.class);
    }
}
