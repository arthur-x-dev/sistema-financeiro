package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.DeleteOwnAccount;
import com.fintrack.auth.application.port.in.DeleteOwnAccountCommand;
import com.fintrack.shared.openapi.Problema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code DELETE /api/v1/users/me}. Como a troca de senha, o controller mora em {@code auth}, dono do limite de tentativas,
 * das sessões e do cookie (ADR-0001 seção 4).
 */
@RestController
@RequestMapping("/api/v1/users/me")
public class ExclusaoDeContaController {

    private static final String PROBLEMA = "application/problem+json";

    private final DeleteOwnAccount exclusao;

    public ExclusaoDeContaController(DeleteOwnAccount exclusao) {
        this.exclusao = exclusao;
    }

    @DeleteMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "excluirConta", summary = "openapi.exclusao.resumo",
            description = "openapi.exclusao.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = DeleteAccountRequest.class),
                            examples = @ExampleObject(name = "exclusao", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "202", description = "openapi.exclusao.202", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.exclusao.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.exclusao.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.exclusao.429",
                headers = @Header(name = "Retry-After", schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<Void> excluir(Principal quem, @Valid @RequestBody DeleteAccountRequest pedido,
            HttpServletRequest http) {
        exclusao.delete(new DeleteOwnAccountCommand(UUID.fromString(quem.getName()), pedido.currentPassword(),
                http.getRemoteAddr()));
        return RespostaDeSessao.aceitaEEncerrada();
    }

    private static final String EXEMPLO_PEDIDO = """
            {"currentPassword": "exemplo-senha-longa-123"}""";
}
