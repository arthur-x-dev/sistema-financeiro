package com.fintrack.users.api;

import com.fintrack.shared.openapi.Problema;
import com.fintrack.users.application.port.in.FindDataExport;
import com.fintrack.users.application.port.in.RequestDataExport;
import com.fintrack.users.application.port.in.RequestDataExportCommand;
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
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/users/me/data-exports}: a exportação dos dados de quem está autenticado; o dono vem do {@link Principal}. */
@RestController
@RequestMapping("/api/v1/users/me/data-exports")
public class DataExportController {

    private static final String PROBLEMA = "application/problem+json";

    private final RequestDataExport pedido;
    private final FindDataExport leitura;

    public DataExportController(RequestDataExport pedido, FindDataExport leitura) {
        this.pedido = pedido;
        this.leitura = leitura;
    }

    @PostMapping
    @Operation(operationId = "pedirExportacao", summary = "openapi.exportacao.pedir.resumo",
            description = "openapi.exportacao.pedir.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "202", description = "openapi.exportacao.pedir.202",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = DataExportResponse.class),
                        examples = @ExampleObject(name = "pedido", value = EXEMPLO_PENDENTE))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<DataExportResponse> pedir(Principal quem, HttpServletRequest http) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DataExportResponse.de(
                pedido.request(new RequestDataExportCommand(UUID.fromString(quem.getName()), http.getRemoteAddr()))));
    }

    @GetMapping("/{id}")
    @Operation(operationId = "lerExportacao", summary = "openapi.exportacao.ler.resumo",
            description = "openapi.exportacao.ler.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.exportacao.ler.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = DataExportResponse.class),
                        examples = @ExampleObject(name = "exportacao", value = EXEMPLO_PRONTO))),
        @ApiResponse(responseCode = "400", description = "openapi.exportacao.ler.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.exportacao.ler.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    DataExportResponse ler(Principal quem,
            @Parameter(description = "openapi.exportacao.id", example = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b")
            @PathVariable("id") UUID id) {
        return DataExportResponse.de(leitura.find(UUID.fromString(quem.getName()), id));
    }

    private static final String EXEMPLO_PENDENTE = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "status": "PENDING",
             "requestedAt": "2026-01-15T12:00:00Z"}""";

    private static final String EXEMPLO_PRONTO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "status": "READY",
             "requestedAt": "2026-01-15T12:00:00Z", "completedAt": "2026-01-15T12:01:00Z",
             "expiresAt": "2026-01-22T12:01:00Z",
             "data": {"users": [{"email": "pessoa@exemplo.com", "display_name": "Pessoa"}],
                      "consents": [{"purpose": "TERMS", "granted_at": "2026-01-10T12:00:00Z"}]}}""";
}
