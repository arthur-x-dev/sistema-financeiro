package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.ChangeOwnPassword;
import com.fintrack.auth.application.port.in.ChangeOwnPasswordCommand;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.CampoInvalidoException;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code PUT /api/v1/users/me/password}. A rota é do usuário, mas o controller mora em {@code auth}, dono das sessões e do
 * cookie que ela emite (ADR-0001 seção 4, nota de 2026-12-26).
 */
@RestController
@RequestMapping("/api/v1/users/me/password")
public class ChangePasswordController {

    private static final String PROBLEMA = "application/problem+json";

    private final ChangeOwnPassword troca;

    public ChangePasswordController(ChangeOwnPassword troca) {
        this.troca = troca;
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "trocarSenha", summary = "openapi.troca.resumo", description = "openapi.troca.descricao",
            security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ChangePasswordRequest.class),
                            examples = @ExampleObject(name = "troca", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.troca.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = LoginResponse.class),
                        examples = @ExampleObject(name = "sessao", value = LoginController.EXEMPLO_SUCESSO))),
        @ApiResponse(responseCode = "400", description = "openapi.troca.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.troca.429",
                headers = @Header(name = "Retry-After", schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<LoginResponse> trocar(Principal quem, @Valid @RequestBody ChangePasswordRequest pedido,
            HttpServletRequest http) {
        if (pedido.newPassword().equals(pedido.currentPassword())) {
            throw new CampoInvalidoException("newPassword", "validation.senha-igual");
        }
        return RespostaDeSessao.de(troca.change(new ChangeOwnPasswordCommand(UUID.fromString(quem.getName()),
                pedido.currentPassword(), pedido.newPassword(), http.getRemoteAddr())));
    }

    private static final String EXEMPLO_PEDIDO = """
            {"currentPassword": "exemplo-senha-longa-123", "newPassword": "exemplo-outra-senha-456"}""";
}
