package com.fintrack.users.api;

import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UpdateProfile;
import com.fintrack.users.application.port.in.UpdateProfileCommand;
import com.fintrack.users.application.port.in.UserProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET} e {@code PATCH /api/v1/users/me}: o usuário só vê e só edita a si mesmo, porque o id vem só do nome do
 * {@link Principal} que a cadeia de segurança autenticou. A versão do perfil viaja na {@code ETag}, e a edição a exige de
 * volta no {@code If-Match}.
 */
@RestController
@RequestMapping("/api/v1/users/me")
public class MeController {

    private static final String PROBLEMA = "application/problem+json";

    /** Exatamente a forma que o {@code GET} manda; 18 dígitos cabem num {@code long}. */
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");

    private final FindProfile perfis;
    private final UpdateProfile edicao;

    public MeController(FindProfile perfis, UpdateProfile edicao) {
        this.perfis = perfis;
        this.edicao = edicao;
    }

    @GetMapping
    @Operation(operationId = "meuPerfil", summary = "openapi.eu.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.eu.200",
                headers = @Header(name = HttpHeaders.ETAG, description = "openapi.perfil.etag",
                        schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = MeResponse.class),
                        examples = @ExampleObject(name = "perfil", value = EXEMPLO))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    MeResponse meuPerfil(Principal quem, HttpServletResponse resposta) {
        // vazio aqui é quem foi bloqueado ou excluído entre a autenticação e esta leitura
        return comEtag(perfis.find(UUID.fromString(quem.getName())).orElseThrow(NaoAutenticadoException::new),
                resposta);
    }

    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "editarPerfil", summary = "openapi.perfil.resumo",
            description = "openapi.perfil.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = UpdateProfileRequest.class),
                            examples = @ExampleObject(name = "edicao", value = EXEMPLO_EDICAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.perfil.200",
                headers = @Header(name = HttpHeaders.ETAG, description = "openapi.perfil.etag",
                        schema = @Schema(type = "string")),
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = MeResponse.class),
                        examples = @ExampleObject(name = "perfil", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.perfil.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.perfil.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    MeResponse editarPerfil(Principal quem,
            @Parameter(description = "openapi.perfil.if-match", example = "\"7\"")
            @RequestHeader(HttpHeaders.IF_MATCH) String versao,
            @Valid @RequestBody UpdateProfileRequest pedido, HttpServletRequest http, HttpServletResponse resposta) {
        long esperada = versaoDe(versao);
        if (pedido.semCampos()) {
            throw new CampoInvalidoException("body", "validation.sem-campos");
        }
        return comEtag(edicao.update(new UpdateProfileCommand(UUID.fromString(quem.getName()), esperada,
                pedido.getDisplayName(), pedido.getLocale(), pedido.getTimezone(), http.getRemoteAddr())), resposta);
    }

    private static long versaoDe(String etag) {
        Matcher forma = ETAG.matcher(etag);
        if (!forma.matches()) {
            throw new CampoInvalidoException(HttpHeaders.IF_MATCH, "validation.if-match");
        }
        return Long.parseLong(forma.group(1));
    }

    /** Direto na resposta: num {@code ResponseEntity}, o Spring responderia 304 ou 412 por conta própria. */
    private static MeResponse comEtag(UserProfile perfil, HttpServletResponse resposta) {
        resposta.setHeader(HttpHeaders.ETAG, "\"" + perfil.version() + "\"");
        return MeResponse.de(perfil);
    }

    private static final String EXEMPLO_EDICAO = """
            {"displayName": "Ana", "timezone": "America/Recife"}""";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "email": "ana@exemplo.com", "displayName": "Ana",
             "roles": ["USER"], "locale": "pt-BR", "timezone": "America/Sao_Paulo"}""";
}
