package com.fintrack.transactions.api;

import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/transactions}: o dono vem só do {@link Principal}, e a transação de outra pessoa responde como a que
 * não existe. A versão viaja na {@code ETag}, e a edição a exige de volta no {@code If-Match}.
 */
@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionController {

    private static final String PROBLEMA = "application/problem+json";

    /** Exatamente a forma que o {@code GET} manda; 18 dígitos cabem num {@code long}. */
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");

    private final CreateTransaction criacao;
    private final FindTransaction leitura;
    private final UpdateTransaction edicao;
    private final DeleteTransaction exclusao;

    public TransactionController(CreateTransaction criacao, FindTransaction leitura, UpdateTransaction edicao,
            DeleteTransaction exclusao) {
        this.criacao = criacao;
        this.leitura = leitura;
        this.edicao = edicao;
        this.exclusao = exclusao;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "criarTransacao", summary = "openapi.transacoes.criar.resumo",
            description = "openapi.transacoes.criar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateTransactionRequest.class),
                            examples = @ExampleObject(name = "criacao", value = EXEMPLO_CRIACAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.transacoes.criar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = TransactionResponse.class),
                        examples = @ExampleObject(name = "transacao", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.criar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.transacoes.saldo.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    TransactionResponse criar(Principal quem, @Valid @RequestBody CreateTransactionRequest pedido,
            HttpServletRequest http) {
        return TransactionResponse.de(criacao.create(new CreateTransaction.Command(dono(quem), pedido.accountId(),
                pedido.amount(), pedido.direction(), pedido.bookedAt(), pedido.description(), pedido.merchantName(),
                pedido.categoryId(), pedido.notes(), Boolean.TRUE.equals(pedido.international()),
                http.getRemoteAddr())));
    }

    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "lerTransacao", summary = "openapi.transacoes.ler.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.transacoes.ler.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = TransactionResponse.class),
                        examples = @ExampleObject(name = "transacao", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.transacoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    TransactionResponse ler(Principal quem,
            @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id, HttpServletResponse resposta) {
        return comEtag(leitura.find(dono(quem), id).orElseThrow(RecursoNaoEncontradoException::new), resposta);
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "editarTransacao", summary = "openapi.transacoes.editar.resumo",
            description = "openapi.transacoes.editar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = UpdateTransactionRequest.class),
                            examples = @ExampleObject(name = "edicao", value = EXEMPLO_EDICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.transacoes.editar.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = TransactionResponse.class),
                        examples = @ExampleObject(name = "transacao", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.editar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.transacoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.transacoes.editar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    TransactionResponse editar(Principal quem,
            @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id,
            // o exemplo é lido como JSON: uma camada de aspas é do JSON, a outra é da ETag
            @Parameter(description = "openapi.transacoes.if-match", example = "\"\\\"0\\\"\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody UpdateTransactionRequest pedido, HttpServletRequest http,
            HttpServletResponse resposta) {
        long esperada = versaoDe(versao);
        if (pedido.semCampos()) {
            throw new CampoInvalidoException("body", "validation.sem-campos");
        }
        return comEtag(edicao.update(new UpdateTransaction.Command(dono(quem), id, esperada, pedido.getAccountId(),
                pedido.getAmount(), pedido.getDirection(), pedido.getBookedAt(), pedido.getDescription(),
                pedido.getMerchantName(), pedido.getCategoryId(), pedido.getNotes(), pedido.getInternational(),
                pedido.limpos(), http.getRemoteAddr())), resposta);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "excluirTransacao", summary = "openapi.transacoes.excluir.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.transacoes.excluir.204", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.transacoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.transacoes.saldo.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    void excluir(Principal quem, @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id,
            HttpServletRequest http) {
        exclusao.delete(dono(quem), id, http.getRemoteAddr());
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }

    private static long versaoDe(String etag) {
        Matcher forma = ETAG.matcher(etag);
        if (!forma.matches()) {
            throw new CampoInvalidoException(HttpHeaders.IF_MATCH, "validation.if-match-transacao");
        }
        return Long.parseLong(forma.group(1));
    }

    /** Direto na resposta: num {@code ResponseEntity}, o Spring responderia 304 ou 412 por conta própria. */
    private static TransactionResponse comEtag(Transaction transacao, HttpServletResponse resposta) {
        resposta.setHeader(HttpHeaders.ETAG, "\"" + transacao.version() + "\"");
        return TransactionResponse.de(transacao);
    }

    private static final String EXEMPLO_CRIACAO = """
            {"accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "amount": {"amount": "54.90", "currency": "BRL"},
             "direction": "DEBIT", "bookedAt": "2026-01-10T12:00:00Z", "description": "Compra no mercado",
             "merchantName": "Mercado"}""";

    private static final String EXEMPLO_EDICAO = """
            {"description": "Compra da quinzena"}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c", "accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b",
             "amount": {"amount": "54.90", "currency": "BRL"}, "direction": "DEBIT", "status": "POSTED",
             "bookedAt": "2026-01-10T12:00:00Z", "description": "Compra no mercado", "merchantName": "Mercado",
             "categorySource": "NONE", "origin": "MANUAL", "international": false, "version": 0,
             "createdAt": "2026-01-15T12:00:00Z"}""";
}
