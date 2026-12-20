package exemplo.fundacaohttp;

import jakarta.persistence.OptimisticLockException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller de teste da fundação HTTP (M-0004). Mora FORA de {@code com.fintrack}: nunca entra no
 * {@code RequestMappingHandlerMapping} da aplicação nem na matriz de autorização; só as fatias
 * {@code @WebMvcTest} que o importam explicitamente o enxergam. Só usa tipos do Spring e do JDK, de modo que as
 * fatias que dependem dele compilam e falham por COMPORTAMENTO antes de a implementação existir.
 */
@RestController
@RequestMapping("/api/v1/exemplo")
public class ControladorDeContrato {

    /** Corpo de entrada com duas regras de validação. */
    public record NovoItem(@NotBlank String nome, @Min(1) int quantidade) {
    }

    @PostMapping(path = "/itens", consumes = "application/json")
    ResponseEntity<Map<String, Object>> criar(@Valid @RequestBody NovoItem item) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("nome", item.nome(), "quantidade", item.quantidade()));
    }

    @GetMapping("/ok")
    Map<String, String> ok() {
        return Map.of("situacao", "ok");
    }

    @GetMapping("/otimista")
    void otimista() {
        throw new ObjectOptimisticLockingFailureException("ItemDeExemplo", 7L);
    }

    @GetMapping("/otimista-jpa")
    void otimistaJpa() {
        throw new OptimisticLockException("detalhe interno do provedor de persistência");
    }

    @GetMapping("/explode")
    void explode() {
        throw new IllegalStateException(
                "SELECT * FROM users WHERE password_hash = 'segredo' falhou em com.fintrack.interno.ClasseInterna");
    }

    @GetMapping("/so-admin")
    @PreAuthorize("hasRole('ADMIN')")
    Map<String, String> soAdmin() {
        return Map.of("situacao", "admin");
    }

    @GetMapping("/limite")
    Map<String, Integer> limite(@RequestParam @Min(1) int limite) {
        return Map.of("limite", limite);
    }

    @GetMapping("/por-uuid/{id}")
    Map<String, String> porUuid(@PathVariable UUID id) {
        return Map.of("id", id.toString());
    }
}
