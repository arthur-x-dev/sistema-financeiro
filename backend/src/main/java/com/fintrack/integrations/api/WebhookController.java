package com.fintrack.integrations.api;

import com.fintrack.auth.application.port.in.LimiteDeRecusasDoWebhook;
import com.fintrack.integrations.application.port.in.ReceiveWebhook;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidSignatureException;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.shared.openapi.ExemploDeCaminho;
import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.ConteudoGrandeException;
import com.fintrack.shared.problem.FabricaDeProblemas;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/webhooks/{provider}}: público para o bearer, a credencial é a assinatura sobre os bytes. A ordem é
 * provedor, cota, tamanho e só então quem confere; o corpo não tem {@code @RequestBody} para nada o ler antes.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private static final String PROBLEMA = "application/problem+json";
    private static final int TETO = 256 * 1024;

    private final ReceiveWebhook recepcao;
    private final LimiteDeRecusasDoWebhook recusas;
    private final FabricaDeProblemas fabrica;

    public WebhookController(ReceiveWebhook recepcao, LimiteDeRecusasDoWebhook recusas, FabricaDeProblemas fabrica) {
        this.recepcao = recepcao;
        this.recusas = recusas;
        this.fabrica = fabrica;
    }

    @PostMapping("/{provider}")
    @Operation(operationId = "receberWebhook", summary = "openapi.webhooks.receber.resumo",
            description = "openapi.webhooks.receber.descricao")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.webhooks.receber.200", content = @Content),
        @ApiResponse(responseCode = "202", description = "openapi.webhooks.receber.202", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.webhooks.receber.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.webhooks.receber.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.webhooks.receber.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "413", description = "openapi.webhooks.receber.413",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "429", description = "openapi.webhooks.receber.429",
                headers = @Header(name = "Retry-After", schema = @Schema(type = "integer", format = "int32")),
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "503", description = "openapi.webhooks.receber.503",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    @ExemploDeCaminho(status = "404", parametro = "provider", valor = "outro")
    ResponseEntity<Void> receber(
            @Parameter(description = "openapi.webhooks.provider",
                    schema = @Schema(type = "string", allowableValues = {"simulado"}))
            @PathVariable("provider") String provider, HttpServletRequest http) throws IOException {
        if (!recepcao.accepts(provider)) {
            throw new RecursoNaoEncontradoException();
        }
        String ip = http.getRemoteAddr();
        recusas.exigir(ip);
        // o byte a mais é o que denuncia o excesso, com ou sem Content-Length
        byte[] corpo = http.getInputStream().readNBytes(TETO + 1);
        if (corpo.length > TETO) {
            throw new ConteudoGrandeException();
        }
        try {
            ReceiveWebhook.Receipt recibo = recepcao.receive(provider, cabecalhos(http), corpo);
            return ResponseEntity.status(recibo == ReceiveWebhook.Receipt.ACCEPTED ? HttpStatus.ACCEPTED
                    : HttpStatus.OK).build();
        } catch (InvalidSignatureException e) {
            recusas.contar(ip);
            throw new NaoAutenticadoException();
        }
    }

    @ExceptionHandler(InvalidPayloadException.class)
    ResponseEntity<ProblemDetail> ilegivel(HttpServletRequest http) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(fabrica.criar(
                HttpStatus.BAD_REQUEST, "request-rejected", http.getRequestURI(), LocaleContextHolder.getLocale()));
    }

    private static WebhookHeaders cabecalhos(HttpServletRequest http) {
        Map<String, List<String>> todos = new LinkedHashMap<>();
        for (String nome : Collections.list(http.getHeaderNames())) {
            todos.put(nome, Collections.list(http.getHeaders(nome)));
        }
        return new WebhookHeaders(todos);
    }
}
