package exemplo.plantadas.accounts.api;

import exemplo.plantadas.accounts.infrastructure.ContaSpringData;
import org.springframework.stereotype.Controller;

/** R8: controller injeta um Repository do Spring Data (pelo tipo). */
@Controller
public class ControllerComSpringData {
    ContaSpringData dados;
}
