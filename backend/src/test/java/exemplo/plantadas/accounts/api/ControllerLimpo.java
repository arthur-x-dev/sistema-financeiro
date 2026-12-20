package exemplo.plantadas.accounts.api;

import exemplo.plantadas.accounts.application.CasoDeUsoLimpo;
import org.springframework.web.bind.annotation.RestController;

/** Amostra NEGATIVA de R8: controller só fala com caso de uso. */
@RestController
public class ControllerLimpo {
    CasoDeUsoLimpo casoDeUso;
}
