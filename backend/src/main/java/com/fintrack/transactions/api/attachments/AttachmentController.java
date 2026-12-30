package com.fintrack.transactions.api.attachments;

import com.fintrack.shared.openapi.Problema;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.transactions.application.attachments.Attachments;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/** Os comprovantes de uma transação: o dono vem só do {@link Principal}. */
@RestController
@RequestMapping("/api/v1/transactions/{id}/attachments")
public class AttachmentController {

    private static final String PROBLEMA = "application/problem+json";

    private static final String EXEMPLO = """
            {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d", "transactionId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c",
             "fileName": "recibo.pdf", "contentType": "application/pdf", "size": 48213,
             "createdAt": "2026-01-15T12:00:00Z"}""";

    private static final String EXEMPLO_LISTA = "[" + EXEMPLO + "]";

    private static final String EXEMPLO_ENVIO = """
            {"file": "recibo.pdf"}""";

    private final Attachments anexos;

    public AttachmentController(Attachments anexos) {
        this.anexos = anexos;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "anexarComprovante", summary = "openapi.anexos.anexar.resumo",
            description = "openapi.anexos.anexar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = AttachmentUpload.class),
                            examples = @ExampleObject(name = "envio", value = EXEMPLO_ENVIO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.anexos.anexar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = AttachmentResponse.class),
                        examples = @ExampleObject(name = "comprovante", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.anexos.anexar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.transacoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "413", description = "openapi.anexos.anexar.413",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "503", description = "openapi.anexos.503",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    AttachmentResponse anexar(Principal quem,
            @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id,
            MultipartHttpServletRequest pedido) {
        // a primeira leitura do corpo acontece aqui, já autenticado
        List<MultipartFile> partes = pedido.getFiles("file");
        if (partes.isEmpty()) {
            throw new CampoInvalidoException("file", "validation.obrigatorio");
        }
        if (partes.size() > 1) {
            throw new CampoInvalidoException("file", "validation.um-arquivo");
        }
        MultipartFile parte = partes.getFirst();
        try {
            return AttachmentResponse.de(anexos.add(dono(quem), id, parte.getOriginalFilename(), parte.getBytes(),
                    pedido.getRemoteAddr()));
        } catch (IOException e) {
            throw new ServicoIndisponivelException(e);
        }
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listarComprovantes", summary = "openapi.anexos.listar.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.anexos.listar.200",
                content = @Content(mediaType = "application/json",
                        array = @ArraySchema(schema = @Schema(implementation = AttachmentResponse.class)),
                        examples = @ExampleObject(name = "comprovantes", value = EXEMPLO_LISTA))),
        @ApiResponse(responseCode = "400", description = "openapi.transacoes.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.transacoes.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    List<AttachmentResponse> listar(Principal quem,
            @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id) {
        return anexos.list(dono(quem), id).stream().map(AttachmentResponse::de).toList();
    }

    /** Qualquer um dos três tipos no {@code Accept} serve; sai o tipo que o arquivo tem. */
    @GetMapping(path = "/{attachmentId}", produces = {MediaType.APPLICATION_PDF_VALUE, MediaType.IMAGE_PNG_VALUE,
        MediaType.IMAGE_JPEG_VALUE})
    @Operation(operationId = "baixarComprovante", summary = "openapi.anexos.baixar.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "openapi.anexos.baixar.200", content = {
            @Content(mediaType = MediaType.APPLICATION_PDF_VALUE,
                    schema = @Schema(type = "string", format = "binary"),
                    examples = @ExampleObject(name = "pdf", value = "%PDF-1.7")),
            @Content(mediaType = MediaType.IMAGE_PNG_VALUE, schema = @Schema(type = "string", format = "binary"),
                    examples = @ExampleObject(name = "png", value = "PNG")),
            @Content(mediaType = MediaType.IMAGE_JPEG_VALUE, schema = @Schema(type = "string", format = "binary"),
                    examples = @ExampleObject(name = "jpeg", value = "JFIF"))}),
        @ApiResponse(responseCode = "400", description = "openapi.anexos.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.anexos.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "503", description = "openapi.anexos.503",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    ResponseEntity<byte[]> baixar(Principal quem,
            @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id,
            @Parameter(description = "openapi.anexos.id") @PathVariable("attachmentId") UUID attachmentId) {
        Attachments.Content arquivo = anexos.open(dono(quem), id, attachmentId);
        // o ContentDisposition não escapa CR nem LF: o nome já foi gravado sem eles
        String disposicao = ContentDisposition.attachment()
                .filename(arquivo.attachment().fileName(), StandardCharsets.UTF_8).build().toString();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(arquivo.attachment().contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposicao)
                .body(arquivo.bytes());
    }

    @DeleteMapping("/{attachmentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "excluirComprovante", summary = "openapi.anexos.excluir.resumo",
            security = @SecurityRequirement(name = "bearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "openapi.anexos.excluir.204", content = @Content),
        @ApiResponse(responseCode = "400", description = "openapi.anexos.id.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "404", description = "openapi.anexos.404",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    void excluir(Principal quem, @Parameter(description = "openapi.transacoes.id") @PathVariable("id") UUID id,
            @Parameter(description = "openapi.anexos.id") @PathVariable("attachmentId") UUID attachmentId,
            HttpServletRequest http) {
        anexos.delete(dono(quem), id, attachmentId, http.getRemoteAddr());
    }

    private static UUID dono(Principal quem) {
        return UUID.fromString(quem.getName());
    }
}
