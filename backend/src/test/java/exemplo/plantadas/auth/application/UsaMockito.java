package exemplo.plantadas.auth.application;

import org.mockito.Mockito;

/** R12: produção depende de Mockito. */
public class UsaMockito {
    Object falso() {
        return Mockito.mock(Object.class);
    }
}
