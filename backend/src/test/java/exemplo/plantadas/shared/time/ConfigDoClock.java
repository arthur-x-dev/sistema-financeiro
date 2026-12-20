package exemplo.plantadas.shared.time;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Amostra NEGATIVA de R9: a única @Configuration que cria o Clock pode chamar Clock.systemUTC(). */
@Configuration
public class ConfigDoClock {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
