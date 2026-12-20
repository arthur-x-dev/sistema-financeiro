package com.fintrack.testsupport;

import java.time.Clock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Entrega o {@link TestClock} como o ÚNICO bean {@link Clock} do contexto de teste. O código de produção só
 * declara o seu bean de relógio fora do perfil {@code test} (ou condicionado à ausência de outro): quem escolhe
 * o mecanismo é o implementador, e {@code ClockUnicoIT} exige o resultado.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RelogioDeTeste {

    @Bean
    TestClock testClock() {
        return new TestClock();
    }
}
