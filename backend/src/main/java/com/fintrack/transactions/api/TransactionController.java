package com.fintrack.transactions.api;

import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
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
import java.math.BigDecimal;
import java.security.Principal;
import java.time.DateTimeException;
import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    private static final Set<String> ORDENAVEIS = Set.of("bookedAt", "amount", "description");
    private static final String ORDEM_PADRAO = "bookedAt,desc";
    /** O mesmo teto da busca de contas. */
    private static final int BUSCA_MAXIMA = 254;
    /** Quatro dígitos no ano: o {@code LocalDate} sozinho aceitaria mais, com sinal. */
    private static final Pattern DIA = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    /** Sem sinal nem expoente, que o {@code BigDecimal} aceitaria; até a escala da coluna. */
    private static final Pattern VALOR = Pattern.compile("\\d{1,12}(\\.\\d{1,4})?");

    private final CreateTransaction criacao;
    private final FindTransaction leitura;
    private final UpdateTransaction edicao;
    private final DeleteTransaction exclusao;
    private final SearchTransactions busca;
    private final CategorizeTransaction correcao;

    public TransactionController(CreateTransaction criacao, FindTransaction leitura, UpdateTransaction edicao,
            DeleteTransaction exclusao, SearchTransactions busca, CategorizeTransaction correcao) {
        this.criacao = criacao;
        this.leitura = leitura;
        this.edicao = edicao;
        this.exclusao = exclusao;
        this.busca = busca;
        this.correcao = correcao;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarTransacoes", summary = "openapi.transacoes.listar.resumo",
            description = "openapi.transacoes.listar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.transacoes.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "transacoes", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<TransactionResponse> listar(Principal quem,
            @Parameter(description = "openapi.transacoes.listar.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.transacoes.listar.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.transacoes.listar.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort,
            // sem exemplo nos dias: o YAML publicado o leria como data, e a conferência do snapshot acusaria diferença
            @Parameter(description = "openapi.transacoes.listar.from",
                    schema = @Schema(type = "string", format = "date"))
            @RequestParam(name = "from", required = false) String from,
            @Parameter(description = "openapi.transacoes.listar.to",
                    schema = @Schema(type = "string", format = "date"))
            @RequestParam(name = "to", required = false) String to,
            // sem exemplo nos dois ids: um id inventado seria recusado por qualquer pessoa
            @Parameter(description = "openapi.transacoes.listar.accountId")
            @RequestParam(name = "accountId", required = false) UUID accountId,
            @Parameter(description = "openapi.transacoes.listar.categoryId")
            @RequestParam(name = "categoryId", required = false) UUID categoryId,
            // o exemplo é lido como JSON: sem a segunda camada de aspas, o valor em texto sairia como número
            @Parameter(description = "openapi.transacoes.listar.minAmount", example = "\"10.00\"")
            @RequestParam(name = "minAmount", required = false) String minAmount,
            @Parameter(description = "openapi.transacoes.listar.maxAmount", example = "\"500.00\"")
            @RequestParam(name = "maxAmount", required = false) String maxAmount,
            @Parameter(description = "openapi.transacoes.listar.q", example = "mercado")
            @RequestParam(name = "q", required = false) String q,
            @Parameter(description = "openapi.transacoes.listar.filtro-status", schema = @Schema(type = "string",
                    allowableValues = {"PENDING", "POSTED"}), example = "POSTED")
            @RequestParam(name = "status", required = false) String status,
            @Parameter(description = "openapi.transacoes.listar.filtro-direction", schema = @Schema(type = "string",
                    allowableValues = {"CREDIT", "DEBIT"}), example = "DEBIT")
            @RequestParam(name = "direction", required = false) String direction,
            @Parameter(description = "openapi.transacoes.listar.tag", example = "viagem")
            @RequestParam(name = "tag", required = false) String tag) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        LocalDate primeiro = dia("from", from);
        LocalDate ultimo = dia("to", to);
        if (primeiro != null && ultimo != null && ultimo.isBefore(primeiro)) {
            throw new CampoInvalidoException("to", "validation.intervalo-de-dias");
        }
        BigDecimal minimo = valor("minAmount", minAmount);
        BigDecimal maximo = valor("maxAmount", maxAmount);
        if (minimo != null && maximo != null && maximo.compareTo(minimo) < 0) {
            throw new CampoInvalidoException("maxAmount", "validation.intervalo-de-valores");
        }
        Pagina<Transaction> achadas = busca.search(new SearchTransactions.Query(dono(quem), pedido, primeiro, ultimo,
                accountId, categoryId, minimo, maximo, texto(q),
                opcao("status", status, Transaction.Status.values()),
                opcao("direction", direction, Direction.values()), etiqueta(tag)));
        return new Pagina<>(achadas.content().stream().map(TransactionResponse::de).toList(), achadas.page());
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
                pedido.categoryId(), pedido.notes(), Boolean.TRUE.equals(pedido.international()), pedido.tags(),
                pedido.installments(), null, http.getRemoteAddr())));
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
                pedido.limpos(), pedido.getTags(), http.getRemoteAddr())), resposta);
    }

    @PutMapping(path = "/{id}/category", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "categorizarTransacao", summary = "openapi.transacoes.categorizar.resumo",
            description = "openapi.transacoes.categorizar.descricao",
            security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CategorizeTransactionRequest.class),
                            examples = @ExampleObject(name = "correcao", value = EXEMPLO_CORRECAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.transacoes.categorizar.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = TransactionResponse.class),
                        examples = @ExampleObject(name = "transacao", value = EXEMPLO_CORRIGIDA))),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.categorizar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.transacoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.transacoes.categorizar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    TransactionResponse categorizar(Principal quem,
            @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id,
            // o exemplo é lido como JSON: uma camada de aspas é do JSON, a outra é da ETag
            @Parameter(description = "openapi.transacoes.if-match", example = "\"\\\"0\\\"\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody CategorizeTransactionRequest pedido, HttpServletRequest http,
            HttpServletResponse resposta) {
        return comEtag(correcao.categorize(new CategorizeTransaction.Command(dono(quem), id, versaoDe(versao),
                pedido.categoryId(), http.getRemoteAddr())), resposta);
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

    private static LocalDate dia(String campo, String texto) {
        if (texto == null || texto.isEmpty()) {
            return null;
        }
        if (!DIA.matcher(texto).matches()) {
            throw new CampoInvalidoException(campo, "validation.dia");
        }
        try {
            return LocalDate.parse(texto);
        } catch (DateTimeException e) {
            throw new CampoInvalidoException(campo, "validation.dia");
        }
    }

    private static BigDecimal valor(String campo, String texto) {
        if (texto == null || texto.isEmpty()) {
            return null;
        }
        if (!VALOR.matcher(texto).matches()) {
            throw new CampoInvalidoException(campo, "validation.valor-do-filtro");
        }
        return new BigDecimal(texto);
    }

    private static String texto(String q) {
        if (q == null) {
            return null;
        }
        // o Postgres não guarda U+0000 em texto
        if (q.length() > BUSCA_MAXIMA || q.indexOf('\0') >= 0) {
            throw new CampoInvalidoException("q", "validation.busca");
        }
        return q.isBlank() ? null : q;
    }

    /** O filtro vira o que a gravação guarda; o parâmetro não passa pela regra do corpo JSON. */
    private static String etiqueta(String tag) {
        if (tag == null) {
            return null;
        }
        String texto = TextoDeTag.normalizar(tag);
        if (texto.isEmpty()) {
            return null;
        }
        if (!TextoDeTag.valido(texto)) {
            throw new CampoInvalidoException("tag", "validation.tag");
        }
        return texto;
    }

    private static <E extends Enum<E>> E opcao(String campo, String texto, E[] aceitas) {
        if (texto == null || texto.isEmpty()) {
            return null;
        }
        return Arrays.stream(aceitas)
                .filter(opcao -> opcao.name().equals(texto))
                .findFirst()
                .orElseThrow(() -> new CampoInvalidoException(campo, "validation.tipo"));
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
             "merchantName": "Mercado", "tags": ["viagem"]}""";

    private static final String EXEMPLO_EDICAO = """
            {"description": "Compra da quinzena"}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c", "accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b",
             "amount": {"amount": "54.90", "currency": "BRL"}, "direction": "DEBIT", "status": "POSTED",
             "bookedAt": "2026-01-10T12:00:00Z", "description": "Compra no mercado", "merchantName": "Mercado",
             "categorySource": "NONE", "origin": "MANUAL", "international": false, "version": 0,
             "createdAt": "2026-01-15T12:00:00Z", "tags": ["viagem"]}""";

    /** «Mercado», do sistema: id fixo na V11. */
    private static final String EXEMPLO_CORRECAO = """
            {"categoryId": "01940000-0000-7000-8000-000000000002"}""";

    private static final String EXEMPLO_CORRIGIDA = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c", "accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b",
             "amount": {"amount": "54.90", "currency": "BRL"}, "direction": "DEBIT", "status": "POSTED",
             "bookedAt": "2026-01-10T12:00:00Z", "description": "Compra no mercado", "merchantName": "Mercado",
             "categoryId": "01940000-0000-7000-8000-000000000002", "categorySource": "USER", "origin": "MANUAL",
             "international": false, "version": 1, "createdAt": "2026-01-15T12:00:00Z", "tags": []}""";

    private static final String EXEMPLO_LISTA = "{\"content\": [" + EXEMPLO
            + "], \"page\": {\"number\": 0, \"size\": 20, \"totalElements\": 1, \"totalPages\": 1}}";
}
