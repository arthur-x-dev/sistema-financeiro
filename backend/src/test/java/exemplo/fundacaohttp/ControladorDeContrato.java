package exemplo.fundacaohttp;

import jakarta.persistence.OptimisticLockException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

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

    // ---- M-0024: rotas que fazem o Spring MVC gerar, sozinho, cada exceção da seção 3 do ADR-0004 --------------

    /** PATCH só JSON: com {@code text/plain} o 415 leva {@code Accept} e {@code Accept-Patch}. */
    @PatchMapping(path = "/itens/{id}", consumes = "application/json")
    Map<String, String> alterar(@PathVariable String id, @RequestBody Map<String, Object> corpo) {
        return Map.of("id", id);
    }

    /** Cabeçalho obrigatório que é dado, não credencial: ausente é {@code validation} com o nome do cabeçalho. */
    @GetMapping("/com-cabecalho")
    Map<String, String> comCabecalho(@RequestHeader("X-Exemplo-Cabecalho") String valor) {
        return Map.of("valor", valor);
    }

    /** Cookie obrigatório que é dado: ausente é {@code validation} com o nome do cookie. */
    @GetMapping("/com-cookie")
    Map<String, String> comCookie(@CookieValue("exemplo_cookie") String valor) {
        return Map.of("valor", valor);
    }

    /** Parte de multipart obrigatória: ausente é {@code validation} com o nome da parte. */
    @PostMapping(path = "/com-parte", consumes = "multipart/form-data")
    Map<String, String> comParte(@RequestPart("exemplo_parte") MultipartFile parte) {
        return Map.of("nome", String.valueOf(parte.getOriginalFilename()));
    }

    /** Condição de parâmetro não satisfeita: 400 que não é campo a corrigir, logo {@code request-rejected}. */
    @GetMapping(path = "/so-com-modo", params = "modo=exemplo")
    Map<String, String> soComModo() {
        return Map.of("situacao", "modo");
    }

    /** O limite de corpo estourado, como o {@code DispatcherServlet} o lançaria. */
    @PostMapping("/grande")
    void grande() {
        throw new MaxUploadSizeExceededException(1024L);
    }

    /** Qualquer status HTTP lançado pelo controller; o texto da exceção é «detalhe-interno-da-excecao» (nunca no corpo). */
    @GetMapping("/status/{codigo}")
    void status(@PathVariable int codigo) {
        throw new ResponseStatusException(HttpStatusCode.valueOf(codigo), "detalhe-interno-da-excecao");
    }

    /** {@code ErrorResponseException} com o próprio {@code ProblemDetail}: o texto dele não substitui o do bundle. */
    @GetMapping("/erro-de-resposta")
    void erroDeResposta() {
        ProblemDetail dele = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY,
                "detalhe-interno-da-excecao");
        dele.setTitle("titulo-interno-da-excecao");
        throw new ErrorResponseException(HttpStatus.UNPROCESSABLE_ENTITY, dele, null);
    }

    /** {@code ErrorResponseException} com qualquer status 4xx/5xx e texto próprio (nunca no corpo). */
    @GetMapping("/erro-de-resposta/{codigo}")
    void erroDeRespostaComStatus(@PathVariable int codigo) {
        HttpStatusCode status = HttpStatusCode.valueOf(codigo);
        ProblemDetail dele = ProblemDetail.forStatusAndDetail(status, "detalhe-interno-da-excecao");
        dele.setTitle("titulo-interno-da-excecao");
        throw new ErrorResponseException(status, dele, null);
    }
}
