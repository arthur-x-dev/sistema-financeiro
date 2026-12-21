package exemplo.fundacaohttp;

import com.fintrack.shared.problem.AcessoProibidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import java.time.Duration;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller de teste que lança as exceções de domínio do kernel ({@code shared.problem}). Separado do
 * {@link ControladorDeContrato} para que ESTE seja o único que depende de classes de produção ainda inexistentes.
 */
@RestController
@RequestMapping("/api/v1/exemplo-dominio")
public class ControladorDeDominio {

    @GetMapping("/itens/{id}")
    void naoEncontrado(@PathVariable UUID id) {
        throw new RecursoNaoEncontradoException();
    }

    @GetMapping("/proibido")
    void proibido() {
        throw new AcessoProibidoException();
    }

    @PostMapping("/conflito")
    void conflito() {
        throw new ConflitoException();
    }

    @GetMapping("/limite/{segundos}")
    void limiteEmSegundos(@PathVariable long segundos) {
        throw new LimiteExcedidoException(Duration.ofSeconds(segundos));
    }

    @GetMapping("/limite-ms/{milissegundos}")
    void limiteEmMilissegundos(@PathVariable long milissegundos) {
        throw new LimiteExcedidoException(Duration.ofMillis(milissegundos));
    }
}
