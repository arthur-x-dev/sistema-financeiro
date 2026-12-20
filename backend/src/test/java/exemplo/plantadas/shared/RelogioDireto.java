package exemplo.plantadas.shared;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/** R9: lê o relógio do sistema de quatro formas. */
public class RelogioDireto {
    Instant agora() {
        return Instant.now();
    }

    long milis() {
        return System.currentTimeMillis();
    }

    Clock relogio() {
        return Clock.systemUTC();
    }

    LocalDate hoje() {
        return LocalDate.now(java.time.ZoneOffset.UTC);
    }

    OffsetDateTime outro() {
        return OffsetDateTime.now();
    }
}
