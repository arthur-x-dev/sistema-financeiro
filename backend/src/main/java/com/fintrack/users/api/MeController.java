package com.fintrack.users.api;

import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.users.application.port.in.FindProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.security.Principal;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/users/me}: o usuário só vê a si mesmo, porque o id vem só do nome do {@link Principal} que a cadeia de
 * segurança autenticou.
 */
@RestController
@RequestMapping("/api/v1/users/me")
public class MeController {

    private final FindProfile perfis;

    public MeController(FindProfile perfis) {
        this.perfis = perfis;
    }

    @GetMapping
    @Operation(operationId = "meuPerfil", summary = "openapi.eu.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.eu.200",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = MeResponse.class),
                        examples = @ExampleObject(name = "perfil", value = EXEMPLO))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = "application/problem+json",
                        schema = @Schema(implementation = Problema.class)))
    })
    MeResponse meuPerfil(Principal quem) {
        // vazio aqui é quem foi bloqueado ou excluído entre a autenticação e esta leitura
        return perfis.find(UUID.fromString(quem.getName())).map(MeResponse::de)
                .orElseThrow(NaoAutenticadoException::new);
    }

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "email": "ana@exemplo.com", "displayName": "Ana",
             "roles": ["USER"], "locale": "pt-BR", "timezone": "America/Sao_Paulo"}""";
}
