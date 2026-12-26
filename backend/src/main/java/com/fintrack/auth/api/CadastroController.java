package com.fintrack.auth.api;

import com.fintrack.auth.application.port.in.LimiteDoCadastro;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.users.application.port.in.RegisterUser;
import com.fintrack.users.application.port.in.RegisterUserCommand;
import com.fintrack.users.application.port.in.RegisteredUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/auth/register}: rota pública (a matriz de autorização libera só este método e esta rota). O IP
 * que vai à trilha e ao limite é o da conexão ({@code remoteAddr}); {@code X-Forwarded-For} é do cliente e só passa a valer,
 * vindo do proxy interno, na M-0021 (ADR-0003 item 20).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class CadastroController {

    private static final String PROBLEMA = "application/problem+json";

    private final RegisterUser cadastro;
    private final LimiteDoCadastro limite;

    public CadastroController(RegisterUser cadastro, LimiteDoCadastro limite) {
        this.cadastro = cadastro;
        this.limite = limite;
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "cadastrar", summary = "openapi.cadastro.resumo",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CadastroRequest.class),
                            examples = @ExampleObject(name = "cadastro", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.cadastro.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = CadastroResponse.class),
                        examples = @ExampleObject(name = "cadastrado", value = EXEMPLO_SUCESSO))),
        @ApiResponse(responseCode = "400", description = "openapi.cadastro.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "403", description = "openapi.cadastro.403",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.cadastro.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.cadastro.429",
                headers = @Header(name = "Retry-After",
                        schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<CadastroResponse> cadastrar(@Valid @RequestBody CadastroRequest pedido, HttpServletRequest http) {
        limite.exigir(http.getRemoteAddr());
        RegisteredUser criado = cadastro.register(new RegisterUserCommand(pedido.email(), pedido.password(),
                pedido.displayName(), pedido.consents(), http.getRemoteAddr()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CadastroResponse(criado.id(), criado.email(), criado.displayName(), criado.roles()));
    }

    private static final String EXEMPLO_PEDIDO = """
            {"email": "ana@exemplo.com", "password": "exemplo-senha-longa-123", "displayName": "Ana",
             "consents": ["TERMS", "DATA_PROCESSING"]}""";

    private static final String EXEMPLO_SUCESSO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "email": "ana@exemplo.com", "displayName": "Ana",
             "roles": ["USER"]}""";
}
