package exemplo.fundacaohttp;

import com.fintrack.shared.money.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Rota de teste com {@code Money} em campo e em lista, sem anotação de formato: a forma JSON é a do conversor. */
@RestController
@RequestMapping("/api/v1/exemplo-dinheiro")
public class ControladorDeDinheiro {

    record Pedido(@NotNull Money price, List<Money> items) {
    }

    @PostMapping("/eco")
    Pedido eco(@Valid @RequestBody Pedido pedido) {
        return pedido;
    }
}
