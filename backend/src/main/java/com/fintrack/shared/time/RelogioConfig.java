package com.fintrack.shared.time;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * O único lugar que lê o relógio do sistema (R9). O resto do código recebe {@link Clock}. Sob o perfil
 * {@code test} o bean é o {@code TestClock} da suíte, por isso esta configuração não existe lá.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!test")
public class RelogioConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
