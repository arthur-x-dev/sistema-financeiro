package com.fintrack.accounts.api;

import com.fintrack.accounts.application.port.in.Institution;
import com.fintrack.accounts.application.port.in.ListInstitutions;
import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/institutions")
public class InstitutionController {

    private static final String PROBLEMA = "application/problem+json";
    private static final Set<String> ORDENAVEIS = Set.of("name");
    private static final String ORDEM_PADRAO = "name,asc";

    private final ListInstitutions listagem;

    public InstitutionController(ListInstitutions listagem) {
        this.listagem = listagem;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarInstituicoes", summary = "openapi.instituicoes.listar.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.instituicoes.listar.200", useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "instituicoes", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.contas.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<InstitutionResponse> listar(
            @Parameter(description = "openapi.admin.usuarios.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.admin.usuarios.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.instituicoes.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort) {
        Pagina<Institution> pagina = listagem.list(PedidoDePagina.de(page, size,
                sort == null || sort.isBlank() ? ORDEM_PADRAO : sort, ORDENAVEIS));
        return new Pagina<>(pagina.content().stream().map(i -> new InstitutionResponse(i.id(), i.name())).toList(),
                pagina.page());
    }

    private static final String EXEMPLO = """
            {"content": [{"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "name": "Nubank"}],
             "page": {"number": 0, "size": 20, "totalElements": 1, "totalPages": 1}}""";
}
