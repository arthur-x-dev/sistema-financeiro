package com.fintrack.accounts.api;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.CreateAccount;
import com.fintrack.accounts.application.port.in.CreateAccountCommand;
import com.fintrack.accounts.application.port.in.DeleteAccount;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.ListAccounts;
import com.fintrack.accounts.application.port.in.UpdateAccount;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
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
import java.util.Arrays;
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
 * {@code /api/v1/accounts}: o dono vem só do {@link Principal}, e a conta de outra pessoa responde como a que não existe.
 * A versão viaja na {@code ETag}, e a edição a exige de volta no {@code If-Match}.
 */
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private static final String PROBLEMA = "application/problem+json";
    private static final Set<String> ORDENAVEIS = Set.of("name", "createdAt");
    private static final String ORDEM_PADRAO = "name,asc";

    /** Exatamente a forma que o {@code GET} manda; 18 dígitos cabem num {@code long}. */
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");

    private final CreateAccount criacao;
    private final FindAccount leitura;
    private final ListAccounts listagem;
    private final UpdateAccount edicao;
    private final DeleteAccount exclusao;

    public AccountController(CreateAccount criacao, FindAccount leitura, ListAccounts listagem, UpdateAccount edicao,
            DeleteAccount exclusao) {
        this.criacao = criacao;
        this.leitura = leitura;
        this.listagem = listagem;
        this.edicao = edicao;
        this.exclusao = exclusao;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarContas", summary = "openapi.contas.listar.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.contas.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "contas", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.contas.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<AccountResponse> listar(Principal quem,
            @Parameter(description = "openapi.admin.usuarios.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.admin.usuarios.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.contas.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "openapi.contas.filtro-type", schema = @Schema(type = "string",
                    allowableValues = {"CHECKING", "SAVINGS", "CREDIT_CARD", "INVESTMENT", "CASH", "OTHER"}),
                    example = "CHECKING")
            @RequestParam(name = "type", required = false) String type) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<AccountView> contas = listagem.list(dono(quem), tipo(type), pedido);
        return new Pagina<>(contas.content().stream().map(AccountResponse::de).toList(), contas.page());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "criarConta", summary = "openapi.contas.criar.resumo",
            security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateAccountRequest.class),
                            examples = @ExampleObject(name = "criacao", value = EXEMPLO_CRIACAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.contas.criar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = AccountResponse.class),
                        examples = @ExampleObject(name = "conta", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.contas.criar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    AccountResponse criar(Principal quem, @Valid @RequestBody CreateAccountRequest pedido, HttpServletRequest http) {
        return AccountResponse.de(criacao.create(new CreateAccountCommand(dono(quem), pedido.type(), pedido.name(),
                pedido.openingBalance(), pedido.institutionId(), pedido.numberLast4(), pedido.creditLimit(),
                pedido.closingDay(), pedido.dueDay(), http.getRemoteAddr())));
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "lerConta", summary = "openapi.contas.ler.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.contas.ler.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = AccountResponse.class),
                        examples = @ExampleObject(name = "conta", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.contas.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.contas.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    AccountResponse ler(Principal quem,
            @Parameter(description = "openapi.contas.id") @PathVariable("id") UUID id, HttpServletResponse resposta) {
        return comEtag(leitura.find(dono(quem), id).orElseThrow(RecursoNaoEncontradoException::new), resposta);
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "editarConta", summary = "openapi.contas.editar.resumo",
            description = "openapi.contas.editar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = UpdateAccountRequest.class),
                            examples = @ExampleObject(name = "edicao", value = EXEMPLO_EDICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.contas.editar.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = AccountResponse.class),
                        examples = @ExampleObject(name = "conta", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.contas.editar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.contas.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.contas.editar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    AccountResponse editar(Principal quem,
            @Parameter(description = "openapi.contas.id") @PathVariable("id") UUID id,
            // o exemplo é lido como JSON: uma camada de aspas é do JSON, a outra é da ETag
            @Parameter(description = "openapi.contas.if-match", example = "\"\\\"0\\\"\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody UpdateAccountRequest pedido, HttpServletRequest http, HttpServletResponse resposta) {
        long esperada = versaoDe(versao);
        if (pedido.semCampos()) {
            throw new CampoInvalidoException("body", "validation.sem-campos");
        }
        return comEtag(edicao.update(new UpdateAccountCommand(dono(quem), id, esperada, pedido.getName(),
                pedido.getOpeningBalance(), pedido.getInstitutionId(), pedido.getNumberLast4(),
                pedido.getCreditLimit(), pedido.getClosingDay(), pedido.getDueDay(), pedido.limpos(),
                http.getRemoteAddr())), resposta);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "excluirContaFinanceira", summary = "openapi.contas.excluir.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.contas.excluir.204", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.contas.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.contas.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.contas.excluir.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    void excluir(Principal quem, @Parameter(description = "openapi.contas.id") @PathVariable("id") UUID id,
            HttpServletRequest http) {
        exclusao.delete(dono(quem), id, http.getRemoteAddr());
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }

    private static AccountType tipo(String type) {
        if (type == null || type.isEmpty()) {
            return null;
        }
        return Arrays.stream(AccountType.values()).filter(t -> t.name().equals(type)).findFirst()
                .orElseThrow(() -> new CampoInvalidoException("type", "validation.tipo"));
    }

    private static long versaoDe(String etag) {
        Matcher forma = ETAG.matcher(etag);
        if (!forma.matches()) {
            throw new CampoInvalidoException(HttpHeaders.IF_MATCH, "validation.if-match-conta");
        }
        return Long.parseLong(forma.group(1));
    }

    /** Direto na resposta: num {@code ResponseEntity}, o Spring responderia 304 ou 412 por conta própria. */
    private static AccountResponse comEtag(AccountView conta, HttpServletResponse resposta) {
        resposta.setHeader(HttpHeaders.ETAG, "\"" + conta.version() + "\"");
        return AccountResponse.de(conta);
    }

    private static final String EXEMPLO_CRIACAO = """
            {"type": "CHECKING", "name": "Conta corrente",
             "openingBalance": {"amount": "100.00", "currency": "BRL"}, "numberLast4": "1234"}""";

    private static final String EXEMPLO_EDICAO = """
            {"name": "Conta principal"}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "type": "CHECKING", "name": "Conta corrente",
             "numberLast4": "1234", "openingBalance": {"amount": "100.00", "currency": "BRL"},
             "balance": {"amount": "100.00", "currency": "BRL"}, "version": 0, "createdAt": "2026-01-15T12:00:00Z"}""";

    private static final String EXEMPLO_LISTA = """
            {"content": [{"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "type": "CHECKING", "name": "Conta corrente",
                          "numberLast4": "1234", "openingBalance": {"amount": "100.00", "currency": "BRL"},
                          "balance": {"amount": "100.00", "currency": "BRL"}, "version": 0,
                          "createdAt": "2026-01-15T12:00:00Z"}],
             "page": {"number": 0, "size": 20, "totalElements": 1, "totalPages": 1}}""";
}
