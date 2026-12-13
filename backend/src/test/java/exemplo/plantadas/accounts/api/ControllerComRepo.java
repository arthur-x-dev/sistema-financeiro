package exemplo.plantadas.accounts.api;

import exemplo.plantadas.accounts.infrastructure.AccountRepository;
import org.springframework.web.bind.annotation.RestController;

/** R8: controller injeta um *Repository (pelo nome). */
@RestController
public class ControllerComRepo {
    AccountRepository repositorio;
}
