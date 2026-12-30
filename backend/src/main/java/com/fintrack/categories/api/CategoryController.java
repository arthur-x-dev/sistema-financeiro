package com.fintrack.categories.api;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.ListCategories;
import com.fintrack.categories.application.port.in.RenameCategory;
import com.fintrack.shared.openapi.ExemploDeCaminho;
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

/** {@code /api/v1/categories}: o dono vem só do {@link Principal} que a cadeia de segurança autenticou. */
@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private static final String PROBLEMA = "application/problem+json";
    private static final Set<String> ORDENAVEIS = Set.of("name");
    private static final String ORDEM_PADRAO = "name,asc";
    /** Alimentação, semeada pela V11: o exemplo de 409 precisa de uma categoria do sistema que exista. */
    private static final String DO_SISTEMA = "01940000-0000-7000-8000-000000000001";
    /** Exatamente a forma que o servidor manda; 18 dígitos cabem num {@code long}. */
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");

    private final ListCategories listagem;
    private final CreateCategory criacao;
    private final RenameCategory edicao;
    private final DeleteCategory exclusao;

    public CategoryController(ListCategories listagem, CreateCategory criacao, RenameCategory edicao,
            DeleteCategory exclusao) {
        this.listagem = listagem;
        this.criacao = criacao;
        this.edicao = edicao;
        this.exclusao = exclusao;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarCategorias", summary = "openapi.categorias.listar.resumo",
            description = "openapi.categorias.listar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.categorias.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "categorias", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.categorias.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<CategoryResponse> listar(Principal quem,
            @Parameter(description = "openapi.categorias.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.categorias.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.categorias.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "openapi.categorias.filtro-kind", schema = @Schema(type = "string",
                    allowableValues = {"EXPENSE", "INCOME", "TRANSFER"}), example = "EXPENSE")
            @RequestParam(name = "kind", required = false) String kind) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<Category> categorias = listagem.list(new ListCategories.Query(dono(quem), pedido, tipo(kind)));
        return new Pagina<>(categorias.content().stream().map(CategoryResponse::de).toList(), categorias.page());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "criarCategoria", summary = "openapi.categorias.criar.resumo",
            description = "openapi.categorias.criar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateCategoryRequest.class),
                            examples = @ExampleObject(name = "categoria", value = EXEMPLO_CRIACAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.categorias.criar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = CategoryResponse.class),
                        examples = @ExampleObject(name = "categoria", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.categorias.criar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.categorias.criar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    CategoryResponse criar(Principal quem, @Valid @RequestBody CreateCategoryRequest pedido,
            HttpServletRequest http) {
        return CategoryResponse.de(criacao.create(new CreateCategory.Command(dono(quem), pedido.name(),
                Category.Kind.valueOf(pedido.kind()), pedido.parentId(), http.getRemoteAddr())));
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "renomearCategoria", summary = "openapi.categorias.renomear.resumo",
            description = "openapi.categorias.renomear.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = RenameCategoryRequest.class),
                            examples = @ExampleObject(name = "nome", value = EXEMPLO_EDICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.categorias.renomear.200",
                headers = @Header(name = HttpHeaders.ETAG, schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = CategoryResponse.class),
                        examples = @ExampleObject(name = "categoria", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.categorias.renomear.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.categorias.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.categorias.renomear.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "id", chave = "validation.tipo")
    @ExemploDeCaminho(status = "409", parametro = "id", valor = DO_SISTEMA)
    CategoryResponse renomear(Principal quem,
            @Parameter(description = "openapi.categorias.id", example = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b")
            @PathVariable("id") UUID id,
            // o exemplo é lido como JSON: uma camada de aspas é do JSON, a outra é da ETag
            @Parameter(description = "openapi.categorias.if-match", example = "\"\\\"0\\\"\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody RenameCategoryRequest pedido, HttpServletRequest http, HttpServletResponse resposta) {
        Category gravada = edicao.rename(new RenameCategory.Command(dono(quem), id, versaoDe(versao), pedido.name(),
                http.getRemoteAddr()));
        resposta.setHeader(HttpHeaders.ETAG, "\"" + gravada.version() + "\"");
        return CategoryResponse.de(gravada);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "excluirCategoria", summary = "openapi.categorias.excluir.resumo",
            description = "openapi.categorias.excluir.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.categorias.excluir.204"),
        @ApiResponse(responseCode = "400", description = "openapi.categorias.excluir.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.categorias.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.categorias.excluir.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCaminho(status = "409", parametro = "id", valor = DO_SISTEMA)
    void excluir(Principal quem,
            @Parameter(description = "openapi.categorias.id", example = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b")
            @PathVariable("id") UUID id,
            HttpServletRequest http) {
        exclusao.delete(new DeleteCategory.Command(dono(quem), id, http.getRemoteAddr()));
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }

    private static Category.Kind tipo(String kind) {
        if (kind == null || kind.isEmpty()) {
            return null;
        }
        return Arrays.stream(Category.Kind.values())
                .filter(k -> k.name().equals(kind))
                .findFirst()
                .orElseThrow(() -> new CampoInvalidoException("kind", "validation.tipo"));
    }

    private static long versaoDe(String etag) {
        Matcher forma = ETAG.matcher(etag);
        if (!forma.matches()) {
            throw new CampoInvalidoException(HttpHeaders.IF_MATCH, "validation.if-match-categoria");
        }
        return Long.parseLong(forma.group(1));
    }

    private static final String EXEMPLO_CRIACAO = """
            {"name": "Pets", "kind": "EXPENSE"}""";

    private static final String EXEMPLO_EDICAO = """
            {"name": "Bichos"}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "name": "Pets", "kind": "EXPENSE", "system": false,
             "version": 0}""";

    private static final String EXEMPLO_LISTA = """
            {"content": [{"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "name": "Pets", "kind": "EXPENSE",
                          "system": false, "version": 0}],
             "page": {"number": 0, "size": 20, "totalElements": 1, "totalPages": 1}}""";
}
