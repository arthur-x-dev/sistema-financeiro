package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.ForgotPasswordCommand;
import com.fintrack.auth.application.port.in.RequestPasswordReset;
import com.fintrack.auth.application.port.in.ResetPassword;
import com.fintrack.auth.application.port.in.ResetPasswordCommand;
import com.fintrack.shared.openapi.ExemploDeCampo;
import com.fintrack.shared.openapi.Problema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/auth/password/forgot} e {@code /reset}: rotas públicas. O pedido responde sempre 202 sem corpo; a
 * redefinição não abre sessão. O IP é o da conexão ({@code remoteAddr}), como no cadastro.
 */
@RestController
@RequestMapping("/api/v1/auth/password")
public class PasswordResetController {

    private static final String PROBLEMA = "application/problem+json";

    private final RequestPasswordReset pedido;
    private final ResetPassword redefinicao;

    public PasswordResetController(RequestPasswordReset pedido, ResetPassword redefinicao) {
        this.pedido = pedido;
        this.redefinicao = redefinicao;
    }

    @PostMapping(path = "/forgot", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "esqueciMinhaSenha", summary = "openapi.esqueci.resumo",
            description = "openapi.esqueci.descricao",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ForgotPasswordRequest.class),
                            examples = @ExampleObject(name = "pedido", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "202", description = "openapi.esqueci.202", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.esqueci.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.esqueci.429",
                headers = @Header(name = "Retry-After",
                        schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<Void> esqueci(@Valid @RequestBody ForgotPasswordRequest corpo, HttpServletRequest http) {
        pedido.request(new ForgotPasswordCommand(corpo.email(), http.getRemoteAddr()));
        return ResponseEntity.accepted().build();
    }

    @PostMapping(path = "/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "redefinirSenha", summary = "openapi.redefinir.resumo",
            description = "openapi.redefinir.descricao",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = ResetPasswordRequest.class),
                            examples = @ExampleObject(name = "redefinicao", value = EXEMPLO_REDEFINICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.redefinir.204", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.redefinir.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCampo(campo = "token", chave = "validation.reset-token")
    ResponseEntity<Void> redefinir(@Valid @RequestBody ResetPasswordRequest corpo, HttpServletRequest http) {
        redefinicao.reset(new ResetPasswordCommand(corpo.token(), corpo.password(), http.getRemoteAddr()));
        return ResponseEntity.noContent().build();
    }

    private static final String EXEMPLO_PEDIDO = """
            {"email": "ana@exemplo.com"}""";

    private static final String EXEMPLO_REDEFINICAO = """
            {"token": "exemplo-token-do-link", "password": "exemplo-senha-longa-123"}""";
}
