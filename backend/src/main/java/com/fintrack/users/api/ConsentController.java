package com.fintrack.users.api;

import com.fintrack.shared.openapi.ExemploDeCaminho;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.GrantConsent;
import com.fintrack.users.application.port.in.GrantConsentCommand;
import com.fintrack.users.application.port.in.GrantResult;
import com.fintrack.users.application.port.in.ListConsents;
import com.fintrack.users.application.port.in.RevokeConsent;
import com.fintrack.users.application.port.in.RevokeConsentCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/users/me/consents}: os consentimentos de quem está autenticado, e só dele: o id vem do {@link Principal}. */
@RestController
@RequestMapping("/api/v1/users/me/consents")
public class ConsentController {

    private static final String PROBLEMA = "application/problem+json";

    private final ListConsents listagem;
    private final GrantConsent concessao;
    private final RevokeConsent revogacao;

    public ConsentController(ListConsents listagem, GrantConsent concessao, RevokeConsent revogacao) {
        this.listagem = listagem;
        this.concessao = concessao;
        this.revogacao = revogacao;
    }

    @GetMapping
    @Operation(operationId = "listarConsentimentos", summary = "openapi.consentimento.listar.resumo",
            description = "openapi.consentimento.listar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.consentimento.listar.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = ConsentsResponse.class),
                        examples = @ExampleObject(name = "consentimentos", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ConsentsResponse listar(Principal quem) {
        return ConsentsResponse.de(listagem.list(UUID.fromString(quem.getName())));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "concederConsentimento", summary = "openapi.consentimento.conceder.resumo",
            description = "openapi.consentimento.conceder.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = GrantConsentRequest.class),
                            examples = @ExampleObject(name = "concessao", value = EXEMPLO_PEDIDO))))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.consentimento.conceder.200",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = ConsentResponse.class),
                        examples = @ExampleObject(name = "consentimento", value = EXEMPLO_VIGENTE))),
        @ApiResponse(responseCode = "201", description = "openapi.consentimento.conceder.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = ConsentResponse.class),
                        examples = @ExampleObject(name = "consentimento", value = EXEMPLO_VIGENTE))),
        @ApiResponse(responseCode = "400", description = "openapi.consentimento.conceder.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.consentimento.conceder.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<ConsentResponse> conceder(Principal quem, @Valid @RequestBody GrantConsentRequest pedido,
            HttpServletRequest http) {
        GrantResult resultado = concessao.grant(new GrantConsentCommand(UUID.fromString(quem.getName()),
                pedido.purpose(), pedido.policyVersion(), http.getRemoteAddr()));
        return ResponseEntity.status(resultado.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ConsentResponse.de(resultado.consent()));
    }

    @DeleteMapping("/{purpose}")
    @Operation(operationId = "revogarConsentimento", summary = "openapi.consentimento.revogar.resumo",
            description = "openapi.consentimento.revogar.descricao", security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.consentimento.revogar.204", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.consentimento.revogar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.consentimento.revogar.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.consentimento.revogar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    // TERMS, o primeiro do enum, é obrigatório: revogá-lo dá 409, e não 404
    @ExemploDeCaminho(status = "404", parametro = "purpose", valor = "BANK_SHARING")
    ResponseEntity<Void> revogar(Principal quem,
            @Parameter(description = "openapi.consentimento.purpose", schema = @Schema(type = "string",
                    allowableValues = {"TERMS", "DATA_PROCESSING", "BANK_SHARING"}), example = "BANK_SHARING")
            @PathVariable("purpose") String purpose, HttpServletRequest http) {
        ConsentPurpose finalidade = FinalidadeExata.de(purpose)
                .orElseThrow(() -> new CampoInvalidoException("purpose", "validation.tipo"));
        revogacao.revoke(new RevokeConsentCommand(UUID.fromString(quem.getName()), finalidade, http.getRemoteAddr()));
        return ResponseEntity.noContent().build();
    }

    private static final String EXEMPLO_PEDIDO = """
            {"purpose": "BANK_SHARING", "policyVersion": "v1"}""";

    private static final String EXEMPLO_VIGENTE = """
            {"purpose": "BANK_SHARING", "status": "GRANTED", "mandatory": false, "policyVersion": "v1",
             "grantedAt": "2026-01-15T12:00:00Z"}""";

    private static final String EXEMPLO_LISTA = """
            {"currentPolicyVersion": "v1", "consents": [
              {"purpose": "TERMS", "status": "GRANTED", "mandatory": true, "policyVersion": "v1",
               "grantedAt": "2026-01-15T12:00:00Z"},
              {"purpose": "DATA_PROCESSING", "status": "GRANTED", "mandatory": true, "policyVersion": "v1",
               "grantedAt": "2026-01-15T12:00:00Z"},
              {"purpose": "BANK_SHARING", "status": "NOT_GRANTED", "mandatory": false}]}""";
}
