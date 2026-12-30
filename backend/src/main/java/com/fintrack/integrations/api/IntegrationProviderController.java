package com.fintrack.integrations.api;

import com.fintrack.integrations.application.port.in.ListProviders;
import com.fintrack.shared.openapi.Problema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/integrations/providers")
public class IntegrationProviderController {

    private static final String PROBLEMA = "application/problem+json";

    private final ListProviders provedores;

    public IntegrationProviderController(ListProviders provedores) {
        this.provedores = provedores;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarProvedores", summary = "openapi.conexoes.provedores.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.conexoes.provedores.200",
                content = @Content(mediaType = "application/json",
                        array = @ArraySchema(schema = @Schema(implementation = ProviderResponse.class)),
                        examples = @ExampleObject(name = "provedores", value = EXEMPLO))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    List<ProviderResponse> listar() {
        return provedores.providers().stream()
                .map(p -> new ProviderResponse(p.value(), Provedores.simulado(p.value())))
                .toList();
    }

    private static final String EXEMPLO = """
            [{"id": "simulado", "simulated": true}]""";
}
