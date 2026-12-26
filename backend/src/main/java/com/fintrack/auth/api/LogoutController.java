package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.Logout;
import com.fintrack.auth.application.port.in.LogoutCommand;
import com.fintrack.shared.openapi.Problema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/auth/logout}: a credencial é o access token, então o formulário de outro site não sai por ninguém; o
 * cookie só diz qual sessão encerrar. Ele é apagado depois de a revogação estar gravada, para o 503 poder ser repetido.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class LogoutController {

    private static final String PROBLEMA = "application/problem+json";

    private final Logout logout;

    public LogoutController(Logout logout) {
        this.logout = logout;
    }

    @PostMapping("/logout")
    @Operation(operationId = "sair", summary = "openapi.logout.resumo", description = "openapi.logout.descricao",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.logout.204", content = @Content),
        @ApiResponse(responseCode = "401", description = "openapi.logout.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "503", description = "openapi.logout.503",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<Void> sair(Authentication autenticacao, HttpServletRequest http) {
        AuthenticatedUser quem = (AuthenticatedUser) Objects.requireNonNull(autenticacao.getDetails());
        logout.logout(new LogoutCommand(quem.id(), quem.jti(), quem.expiraEm(), RespostaDeSessao.refreshTokenDe(http),
                http.getRemoteAddr()));
        return RespostaDeSessao.encerrada();
    }
}
