package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.RequestOwnDataExport;
import com.fintrack.auth.application.port.in.RequestOwnDataExportCommand;
import com.fintrack.shared.openapi.Problema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/users/me/data-exports}. Pede a senha atual, então mora em {@code auth}, dono do limite de tentativas
 * (ADR-0001 seção 4); a leitura fica em {@code users}, e o {@link Tag} mantém as duas juntas no contrato.
 */
@RestController
@RequestMapping("/api/v1/users/me/data-exports")
@Tag(name = "data-export-controller")
public class PedidoDeExportacaoController {

    private static final String PROBLEMA = "application/problem+json";

    private final RequestOwnDataExport exportacao;

    public PedidoDeExportacaoController(RequestOwnDataExport exportacao) {
        this.exportacao = exportacao;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "pedirExportacao", summary = "openapi.exportacao.pedir.resumo",
            description = "openapi.exportacao.pedir.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = DataExportPasswordRequest.class),
                            examples = @ExampleObject(name = "pedido", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "202", description = "openapi.exportacao.pedir.202",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = DataExportAcceptedResponse.class),
                        examples = @ExampleObject(name = "pedido", value = EXEMPLO_PENDENTE))),
        @ApiResponse(responseCode = "400", description = "openapi.exportacao.pedir.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.exportacao.pedir.429",
                headers = @Header(name = "Retry-After", schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<DataExportAcceptedResponse> pedir(Principal quem, @Valid @RequestBody DataExportPasswordRequest pedido,
            HttpServletRequest http) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DataExportAcceptedResponse.de(exportacao.request(
                new RequestOwnDataExportCommand(UUID.fromString(quem.getName()), pedido.currentPassword(),
                        http.getRemoteAddr()))));
    }

    private static final String EXEMPLO_PEDIDO = """
            {"currentPassword": "exemplo-senha-longa-123"}""";

    private static final String EXEMPLO_PENDENTE = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "status": "PENDING",
             "requestedAt": "2026-01-15T12:00:00Z"}""";
}
