package exemplo.fundacaohttp;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Listagem de teste de 45 itens fictícios, com {@code sort} liberado só para {@code nome} e {@code criadoEm}. */
@RestController
@RequestMapping("/api/v1/exemplo-paginado")
public class ControladorDePaginacao {

    private static final int TOTAL = 45;

    @GetMapping("/itens")
    ResponseEntity<Pagina<Map<String, String>>> listar(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, @RequestParam(required = false) String sort) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort, Set.of("nome", "criadoEm"));
        long de = Math.min(pedido.offset(), TOTAL);
        long ate = Math.min(de + pedido.size(), TOTAL);
        List<Map<String, String>> fatia = IntStream.range((int) de, (int) ate)
                .mapToObj(i -> Map.of("nome", "item-%02d".formatted(i))).toList();
        return ResponseEntity.ok()
                .header("X-Teste-Campo", String.valueOf(pedido.campo()))
                .header("X-Teste-Direcao", String.valueOf(pedido.direcao()))
                .body(Pagina.de(fatia, pedido, TOTAL));
    }
}
