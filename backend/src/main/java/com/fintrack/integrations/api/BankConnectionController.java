package com.fintrack.integrations.api;

import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.application.port.in.FindConnection;
import com.fintrack.integrations.application.port.in.ListConnections;
import com.fintrack.integrations.application.port.in.StartConnection;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/bank-connections}: o dono vem só do {@link Principal}, e a conexão de outra pessoa responde como a que
 * não existe.
 */
@RestController
@RequestMapping("/api/v1/bank-connections")
public class BankConnectionController {

    private static final String PROBLEMA = "application/problem+json";
    private static final Set<String> ORDENAVEIS = Set.of("createdAt");
    private static final String ORDEM_PADRAO = "createdAt,desc";

    private final StartConnection inicio;
    private final ListConnections listagem;
    private final FindConnection leitura;

    public BankConnectionController(StartConnection inicio, ListConnections listagem, FindConnection leitura) {
        this.inicio = inicio;
        this.listagem = listagem;
        this.leitura = leitura;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarConexoes", summary = "openapi.conexoes.listar.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.conexoes.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "conexoes", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.conexoes.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<BankConnectionResponse> listar(Principal quem,
            @Parameter(description = "openapi.conexoes.listar.status", schema = @Schema(type = "string",
                    allowableValues = {"PENDING", "ACTIVE", "EXPIRED", "REVOKED", "ERROR"}), example = "ACTIVE")
            @RequestParam(name = "status", required = false) String status,
            @Parameter(description = "openapi.conexoes.listar.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.conexoes.listar.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.conexoes.listar.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<ConnectionView> achadas = listagem.list(dono(quem), estado(status), pedido);
        return new Pagina<>(achadas.content().stream().map(BankConnectionResponse::de).toList(), achadas.page());
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "obterConexao", summary = "openapi.conexoes.obter.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.conexoes.obter.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = BankConnectionResponse.class),
                        examples = @ExampleObject(name = "conexao", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.conexoes.obter.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.conexoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    BankConnectionResponse obter(Principal quem,
            @Parameter(description = "openapi.conexoes.id") @PathVariable("id") UUID id) {
        return leitura.find(dono(quem), id).map(BankConnectionResponse::de)
                .orElseThrow(RecursoNaoEncontradoException::new);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "iniciarConexao", summary = "openapi.conexoes.iniciar.resumo",
            description = "openapi.conexoes.iniciar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateBankConnectionRequest.class),
                            examples = @ExampleObject(name = "inicio", value = EXEMPLO_INICIO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.conexoes.iniciar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = StartedBankConnectionResponse.class),
                        examples = @ExampleObject(name = "conexao", value = EXEMPLO_CRIADA))),
        @ApiResponse(responseCode = "400", description = "openapi.conexoes.iniciar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.conexoes.iniciar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "503", description = "openapi.conexoes.iniciar.503",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "institutionId", chave = "validation.tipo")
    StartedBankConnectionResponse iniciar(Principal quem, @RequestBody CreateBankConnectionRequest pedido,
            HttpServletRequest http) {
        return StartedBankConnectionResponse.de(inicio.start(
                new StartConnection.Command(dono(quem), pedido.institutionId(), http.getRemoteAddr())));
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }

    private static ConnectionStatus estado(String status) {
        if (status == null || status.isEmpty()) {
            return null;
        }
        return Arrays.stream(ConnectionStatus.values())
                .filter(s -> s.name().equals(status))
                .findFirst()
                .orElseThrow(() -> new CampoInvalidoException("status", "validation.tipo"));
    }

    private static final String EXEMPLO_INICIO = """
            {"institutionId": "019b76da-a800-7000-8000-000000000001"}""";

    private static final String CAMPOS = """
            "id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "institutionId": "019b76da-a800-7000-8000-000000000001",
             "provider": "simulado", "simulated": true, "status": "PENDING", "createdAt": "2026-01-15T12:00:00Z\"""";

    private static final String EXEMPLO = "{" + CAMPOS + "}";

    private static final String EXEMPLO_CRIADA = "{" + CAMPOS + ", \"handoff\": {\"type\": \"REDIRECT\", "
            + "\"url\": \"https://provedor.exemplo/consentir\", \"expiresAt\": \"2026-01-15T12:10:00Z\"}}";

    private static final String EXEMPLO_LISTA = "{\"content\": [" + EXEMPLO
            + "], \"page\": {\"number\": 0, \"size\": 20, \"totalElements\": 1, \"totalPages\": 1}}";
}
