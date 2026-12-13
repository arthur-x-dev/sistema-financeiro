package exemplo.plantadas.shared;

import java.time.Clock;
import java.time.Instant;

/** Amostra NEGATIVA de R9: usa o Clock recebido. */
public class RelogioInjetado {
    Instant agora(Clock relogio) {
        return Instant.now(relogio);
    }
}
