package com.fintrack.users.api.admin;

import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.users.application.port.in.ListUsers;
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
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/admin/users}: quem exige o papel {@code ADMIN} é a cadeia de segurança, pelo prefixo. */
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUsersController {

    private static final String PROBLEMA = "application/problem+json";
    private static final Set<String> ORDENAVEIS = Set.of("createdAt", "email", "displayName");
    /** Conta nova vai para o fim e não empurra as páginas já vistas. */
    private static final String ORDEM_PADRAO = "createdAt,asc";
    /** O tamanho máximo de um e-mail. */
    private static final int BUSCA_MAXIMA = 254;

    private final ListUsers listagem;

    public AdminUsersController(ListUsers listagem) {
        this.listagem = listagem;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarUsuarios", summary = "openapi.admin.usuarios.listar.resumo",
            description = "openapi.admin.usuarios.listar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.admin.usuarios.listar.200",
                useReturnTypeSchema = true,
                content = @Content(mediaType = "application/json",
                        examples = @ExampleObject(name = "usuarios", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.admin.usuarios.listar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "403", description = "openapi.admin.usuarios.listar.403",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "size", chave = "validation.paginacao")
    Pagina<AdminUserResponse> listar(Principal quem,
            @Parameter(description = "openapi.admin.usuarios.page", example = "0")
            @RequestParam(name = "page", required = false) Integer page,
            @Parameter(description = "openapi.admin.usuarios.size", example = "20")
            @RequestParam(name = "size", required = false) Integer size,
            @Parameter(description = "openapi.admin.usuarios.sort", example = ORDEM_PADRAO)
            @RequestParam(name = "sort", required = false) String sort,
            @Parameter(description = "openapi.admin.usuarios.q", example = "ana")
            @RequestParam(name = "q", required = false) String q,
            @Parameter(description = "openapi.admin.usuarios.filtro-status", schema = @Schema(type = "string",
                    allowableValues = {"ACTIVE", "LOCKED", "PENDING_DELETION"}), example = "ACTIVE")
            @RequestParam(name = "status", required = false) String status,
            HttpServletRequest http) {
        PedidoDePagina pedido = PedidoDePagina.de(page, size, sort == null || sort.isBlank() ? ORDEM_PADRAO : sort,
                ORDENAVEIS);
        Pagina<ListUsers.User> contas = listagem.list(new ListUsers.Query(UUID.fromString(quem.getName()), pedido,
                busca(q), situacao(status), http.getRemoteAddr()));
        return new Pagina<>(contas.content().stream().map(AdminUserResponse::de).toList(), contas.page());
    }

    private static String busca(String q) {
        if (q == null) {
            return null;
        }
        // o Postgres não guarda U+0000 em texto
        if (q.length() > BUSCA_MAXIMA || q.indexOf('\0') >= 0) {
            throw new CampoInvalidoException("q", "validation.busca");
        }
        return q.isBlank() ? null : q;
    }

    private static ListUsers.Status situacao(String status) {
        if (status == null || status.isEmpty()) {
            return null;
        }
        return Arrays.stream(ListUsers.Status.values())
                .filter(s -> s.name().equals(status))
                .findFirst()
                .orElseThrow(() -> new CampoInvalidoException("status", "validation.tipo"));
    }

    private static final String EXEMPLO = """
            {"content": [{"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "email": "ana@exemplo.com",
                          "displayName": "Ana", "roles": ["USER"], "status": "ACTIVE",
                          "createdAt": "2026-01-15T12:00:00Z"}],
             "page": {"number": 0, "size": 20, "totalElements": 1, "totalPages": 1}}""";
}
