package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.in.RefreshCommand;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.NaoAutenticadoException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

/**
 * {@code POST /api/v1/auth/refresh}: rota pública, sem corpo; a credencial é o cookie. O controller o lê por conta própria
 * porque a falta dele é 401, não 400 (ADR-0004). O 401 não mexe no cookie: atrasado, apagaria o de um login mais novo.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class RefreshController {

    private static final String PROBLEMA = "application/problem+json";

    private final Refresh refresh;

    public RefreshController(Refresh refresh) {
        this.refresh = refresh;
    }

    @PostMapping("/refresh")
    @Operation(operationId = "renovar", summary = "openapi.refresh.resumo", description = "openapi.refresh.descricao")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.refresh.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = LoginResponse.class),
                        examples = @ExampleObject(name = "sessao", value = LoginController.EXEMPLO_SUCESSO))),
        @ApiResponse(responseCode = "401", description = "openapi.refresh.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<LoginResponse> renovar(HttpServletRequest http) {
        Cookie cookie = WebUtils.getCookie(http, RespostaDeSessao.COOKIE);
        if (cookie == null || cookie.getValue().isEmpty()) {
            throw new NaoAutenticadoException();
        }
        return RespostaDeSessao.de(refresh.refresh(new RefreshCommand(cookie.getValue(), http.getRemoteAddr())));
    }
}
