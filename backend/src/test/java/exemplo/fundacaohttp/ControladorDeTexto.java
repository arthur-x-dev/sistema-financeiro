package exemplo.fundacaohttp;

import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rota de teste com texto sem nenhuma anotação, em campo, em lista e em objeto aninhado: o que a regra de texto recusar
 * aqui, recusa em qualquer rota que ainda vai nascer.
 */
@RestController
@RequestMapping("/api/v1/exemplo-texto")
public class ControladorDeTexto {

    record Interno(String nome) {
    }

    record Pedido(String texto, List<String> lista, Interno interno) {
    }

    @PostMapping("/eco")
    Pedido eco(@RequestBody Pedido pedido) {
        return pedido;
    }
}
