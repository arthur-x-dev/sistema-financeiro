package com.fintrack.transactions.api;

import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.ListTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.security.Principal;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/tags}: as tags em uso de quem está autenticado; o dono vem só do {@link Principal}. */
@RestController
@RequestMapping("/api/v1/tags")
public class TagController {

    private static final String PROBLEMA = "application/problem+json";

    private static final Set<String> ORDENAVEIS = Set.of("name");
    private static final String ORDEM_PADRAO = "name,asc";

    private static final String EXEMPLO_LISTA = """
            {"content": [{"name": "viagem"}],
             "page": {"number": 0, "size": 20, "totalElements": 1, "totalPages": 1}}""";

    private final ListTags listagem;

    public TagController(ListTags listagem) {
        this.listagem = listagem;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarTags", summary = "openapi.tags.listar.resumo",
            description = "openapi.tags.listar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.tags.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "tags", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.tags.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<TagResponse> listar(Principal quem,
            @Parameter(description = "openapi.tags.listar.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.tags.listar.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.tags.listar.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<String> tags = listagem.list(UUID.fromString(quem.getName()), pedido);
        return new Pagina<>(tags.content().stream().map(TagResponse::new).toList(), tags.page());
    }
}
