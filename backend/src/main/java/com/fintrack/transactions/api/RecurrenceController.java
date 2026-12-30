package com.fintrack.transactions.api;

import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.transactions.application.port.in.CreateRecurrence;
import com.fintrack.transactions.application.port.in.DeleteRecurrence;
import com.fintrack.transactions.application.port.in.ListRecurrences;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.application.port.in.UpdateRecurrence;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/recurrences}: o dono vem só do {@link Principal}, e a recorrência de outra pessoa responde como a que não
 * existe. A versão vem em cada item e na {@code ETag} da edição, que a exige de volta no {@code If-Match}.
 */
@RestController
@RequestMapping("/api/v1/recurrences")
public class RecurrenceController {

    private static final String PROBLEMA = "application/problem+json";

    /** A versão entre aspas; 18 dígitos cabem num {@code long}. */
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");

    private static final Set<String> ORDENAVEIS = Set.of("nextDate", "createdAt", "description");
    private static final String ORDEM_PADRAO = "nextDate,asc";

    private final CreateRecurrence criacao;
    private final ListRecurrences listagem;
    private final UpdateRecurrence edicao;
    private final DeleteRecurrence exclusao;

    public RecurrenceController(CreateRecurrence criacao, ListRecurrences listagem, UpdateRecurrence edicao,
            DeleteRecurrence exclusao) {
        this.criacao = criacao;
        this.listagem = listagem;
        this.edicao = edicao;
        this.exclusao = exclusao;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarRecorrencias", summary = "openapi.recorrencias.listar.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.recorrencias.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "recorrencias", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.recorrencias.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<RecurrenceResponse> listar(Principal quem,
            @Parameter(description = "openapi.recorrencias.listar.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.recorrencias.listar.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.recorrencias.listar.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<Recurrence> achadas = listagem.list(dono(quem), pedido);
        return new Pagina<>(achadas.content().stream().map(RecurrenceResponse::de).toList(), achadas.page());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "criarRecorrencia", summary = "openapi.recorrencias.criar.resumo",
            description = "openapi.recorrencias.criar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateRecurrenceRequest.class),
                            examples = @ExampleObject(name = "criacao", value = EXEMPLO_CRIACAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.recorrencias.criar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = RecurrenceResponse.class),
                        examples = @ExampleObject(name = "recorrencia", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.recorrencias.criar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    RecurrenceResponse criar(Principal quem, @Valid @RequestBody CreateRecurrenceRequest pedido,
            HttpServletRequest http) {
        return RecurrenceResponse.de(criacao.create(new CreateRecurrence.Command(dono(quem), pedido.accountId(),
                pedido.amount(), pedido.direction(), pedido.description(), pedido.merchantName(), pedido.categoryId(),
                pedido.frequency(), pedido.startDate(), pedido.endDate(), http.getRemoteAddr())));
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "editarRecorrencia", summary = "openapi.recorrencias.editar.resumo",
            description = "openapi.recorrencias.editar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = UpdateRecurrenceRequest.class),
                            examples = @ExampleObject(name = "edicao", value = EXEMPLO_EDICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.recorrencias.editar.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = RecurrenceResponse.class),
                        examples = @ExampleObject(name = "recorrencia", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.recorrencias.editar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.recorrencias.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.recorrencias.editar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    RecurrenceResponse editar(Principal quem,
            @Parameter(description = "openapi.recorrencias.id") @PathVariable("id") UUID id,
            // o exemplo é lido como JSON: uma camada de aspas é do JSON, a outra é da ETag
            @Parameter(description = "openapi.recorrencias.if-match", example = "\"\\\"0\\\"\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody UpdateRecurrenceRequest pedido, HttpServletRequest http,
            HttpServletResponse resposta) {
        long esperada = versaoDe(versao);
        if (pedido.semCampos()) {
            throw new CampoInvalidoException("body", "validation.sem-campos");
        }
        Recurrence gravada = edicao.update(new UpdateRecurrence.Command(dono(quem), id, esperada,
                pedido.getAccountId(), pedido.getAmount(), pedido.getDirection(), pedido.getDescription(),
                pedido.getMerchantName(), pedido.getCategoryId(), pedido.getFrequency(), pedido.getEndDate(),
                pedido.limpos(), http.getRemoteAddr()));
        // direto na resposta: num ResponseEntity, o Spring responderia 304 ou 412 por conta própria
        resposta.setHeader(HttpHeaders.ETAG, "\"" + gravada.version() + "\"");
        return RecurrenceResponse.de(gravada);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "excluirRecorrencia", summary = "openapi.recorrencias.excluir.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.recorrencias.excluir.204", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.recorrencias.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.recorrencias.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    void excluir(Principal quem, @Parameter(description = "openapi.recorrencias.id") @PathVariable("id") UUID id,
            HttpServletRequest http) {
        exclusao.delete(dono(quem), id, http.getRemoteAddr());
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }

    private static long versaoDe(String etag) {
        Matcher forma = ETAG.matcher(etag);
        if (!forma.matches()) {
            throw new CampoInvalidoException(HttpHeaders.IF_MATCH, "validation.if-match-recorrencia");
        }
        return Long.parseLong(forma.group(1));
    }

    private static final String EXEMPLO_CRIACAO = """
            {"accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "amount": {"amount": "1500.00", "currency": "BRL"},
             "direction": "DEBIT", "description": "Aluguel", "frequency": "MONTHLY", "startDate": "2026-02-10"}""";

    private static final String EXEMPLO_EDICAO = """
            {"description": "Aluguel do apartamento"}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d", "accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b",
             "amount": {"amount": "1500.00", "currency": "BRL"}, "direction": "DEBIT", "description": "Aluguel",
             "frequency": "MONTHLY", "nextDate": "2026-02-10", "version": 0, "createdAt": "2026-01-15T12:00:00Z"}""";

    private static final String EXEMPLO_LISTA = "{\"content\": [" + EXEMPLO
            + "], \"page\": {\"number\": 0, \"size\": 20, \"totalElements\": 1, \"totalPages\": 1}}";
}
