package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.LoginCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.NaoAutenticadoException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/auth/login}: rota pública. O access token vai só no corpo e o refresh só no cookie
 * {@code fintrack_rt}, que o script da página não lê e que só viaja para {@code /api/v1/auth}. O IP que vai à trilha é o
 * da conexão ({@code remoteAddr}), como no cadastro.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class LoginController {

    static final String COOKIE = "fintrack_rt";
    private static final String CAMINHO_DO_COOKIE = "/api/v1/auth";
    private static final String PROBLEMA = "application/problem+json";

    private final Login login;

    public LoginController(Login login) {
        this.login = login;
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "entrar", summary = "openapi.login.resumo",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = LoginRequest.class),
                            examples = @ExampleObject(name = "login", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.login.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = LoginResponse.class),
                        examples = @ExampleObject(name = "sessao", value = EXEMPLO_SUCESSO))),
        @ApiResponse(responseCode = "400", description = "openapi.login.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.login.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.login.429",
                headers = @Header(name = "Retry-After",
                        schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<LoginResponse> entrar(@Valid @RequestBody LoginRequest pedido, HttpServletRequest http) {
        LoginResult sessao = login.login(new LoginCommand(pedido.email(), pedido.password(), http.getRemoteAddr()))
                .orElseThrow(NaoAutenticadoException::new);
        ResponseCookie cookie = ResponseCookie.from(COOKIE, sessao.refreshToken())
                .path(CAMINHO_DO_COOKIE)
                .maxAge(sessao.refreshTokenTtl())
                .secure(true)
                .httpOnly(true)
                .sameSite("Strict")
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(new LoginResponse(sessao.accessToken(), "Bearer", sessao.accessTokenTtl().toSeconds()));
    }

    private static final String EXEMPLO_PEDIDO = """
            {"email": "ana@exemplo.com", "password": "exemplo-senha-longa-123"}""";

    private static final String EXEMPLO_SUCESSO = """
            {"accessToken": "exemplo-access-token", "tokenType": "Bearer", "expiresIn": 900}""";
}
