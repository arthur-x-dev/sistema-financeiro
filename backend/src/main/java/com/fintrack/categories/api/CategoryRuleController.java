package com.fintrack.categories.api;

import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.categories.application.port.in.ListCategoryRules;
import com.fintrack.categories.application.port.in.UpdateCategoryRule;
import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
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

/** {@code /api/v1/category-rules}: o dono vem só do {@link Principal} que a cadeia de segurança autenticou. */
@RestController
@RequestMapping("/api/v1/category-rules")
public class CategoryRuleController {

    private static final String PROBLEMA = "application/problem+json";
    private static final Set<String> ORDENAVEIS = Set.of("priority", "pattern");
    private static final String ORDEM_PADRAO = "priority,asc";
    /** Exatamente a forma que o servidor manda; 18 dígitos cabem num {@code long}. */
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");

    private final ListCategoryRules listagem;
    private final CreateCategoryRule criacao;
    private final UpdateCategoryRule edicao;
    private final DeleteCategoryRule exclusao;

    public CategoryRuleController(ListCategoryRules listagem, CreateCategoryRule criacao, UpdateCategoryRule edicao,
            DeleteCategoryRule exclusao) {
        this.listagem = listagem;
        this.criacao = criacao;
        this.edicao = edicao;
        this.exclusao = exclusao;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarRegrasDeCategoria", summary = "openapi.regras.listar.resumo",
            description = "openapi.regras.listar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.regras.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "regras", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.regras.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<CategoryRuleResponse> listar(Principal quem,
            @Parameter(description = "openapi.regras.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.regras.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.regras.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<CategoryRule> regras = listagem.list(new ListCategoryRules.Query(dono(quem), pedido));
        return new Pagina<>(regras.content().stream().map(CategoryRuleResponse::de).toList(), regras.page());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "criarRegraDeCategoria", summary = "openapi.regras.criar.resumo",
            description = "openapi.regras.criar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateCategoryRuleRequest.class),
                            examples = @ExampleObject(name = "regra", value = EXEMPLO_CRIACAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.regras.criar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = CategoryRuleResponse.class),
                        examples = @ExampleObject(name = "regra", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.regras.criar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.regras.criar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    CategoryRuleResponse criar(Principal quem, @Valid @RequestBody CreateCategoryRuleRequest pedido,
            HttpServletRequest http) {
        return CategoryRuleResponse.de(criacao.create(new CreateCategoryRule.Command(dono(quem), pedido.matchField(),
                pedido.matchType(), pedido.pattern(), pedido.categoryId(), pedido.prioridadeOuPadrao(),
                http.getRemoteAddr())));
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "editarRegraDeCategoria", summary = "openapi.regras.editar.resumo",
            description = "openapi.regras.editar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = UpdateCategoryRuleRequest.class),
                            examples = @ExampleObject(name = "prioridade", value = EXEMPLO_EDICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.regras.editar.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = CategoryRuleResponse.class),
                        examples = @ExampleObject(name = "regra", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.regras.editar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.regras.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.regras.editar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    CategoryRuleResponse editar(Principal quem,
            @Parameter(description = "openapi.regras.id", example = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b")
            @PathVariable("id") UUID id,
            // o exemplo é lido como JSON: uma camada de aspas é do JSON, a outra é da ETag
            @Parameter(description = "openapi.regras.if-match", example = "\"\\\"0\\\"\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody UpdateCategoryRuleRequest pedido, HttpServletRequest http,
            HttpServletResponse resposta) {
        long esperada = versaoDe(versao);
        if (pedido.semCampos()) {
            throw new CampoInvalidoException("body", "validation.sem-campos");
        }
        CategoryRule gravada = edicao.update(new UpdateCategoryRule.Command(dono(quem), id, esperada,
                pedido.getMatchField(), pedido.getMatchType(), pedido.getPattern(), pedido.getCategoryId(),
                pedido.getPriority(), http.getRemoteAddr()));
        resposta.setHeader(HttpHeaders.ETAG, "\"" + gravada.version() + "\"");
        return CategoryRuleResponse.de(gravada);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "excluirRegraDeCategoria", summary = "openapi.regras.excluir.resumo",
            description = "openapi.regras.excluir.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.regras.excluir.204"),
        @ApiResponse(responseCode = "400", description = "openapi.regras.excluir.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.regras.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    void excluir(Principal quem,
            @Parameter(description = "openapi.regras.id", example = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b")
            @PathVariable("id") UUID id,
            HttpServletRequest http) {
        exclusao.delete(new DeleteCategoryRule.Command(dono(quem), id, http.getRemoteAddr()));
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }

    private static long versaoDe(String etag) {
        Matcher forma = ETAG.matcher(etag);
        if (!forma.matches()) {
            throw new CampoInvalidoException(HttpHeaders.IF_MATCH, "validation.if-match-regra");
        }
        return Long.parseLong(forma.group(1));
    }

    private static final String EXEMPLO_CRIACAO = """
            {"matchField": "DESCRIPTION", "matchType": "CONTAINS", "pattern": "padaria",
             "categoryId": "01940000-0000-7000-8000-000000000002"}""";

    private static final String EXEMPLO_EDICAO = """
            {"priority": 10}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "matchField": "DESCRIPTION", "matchType": "CONTAINS",
             "pattern": "padaria", "categoryId": "01940000-0000-7000-8000-000000000002", "priority": 100,
             "source": "USER", "version": 0}""";

    private static final String EXEMPLO_LISTA = """
            {"content": [{"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "matchField": "DESCRIPTION",
                          "matchType": "CONTAINS", "pattern": "padaria",
                          "categoryId": "01940000-0000-7000-8000-000000000002", "priority": 100, "source": "USER",
                          "version": 0}],
             "page": {"number": 0, "size": 20, "totalElements": 1, "totalPages": 1}}""";
}
