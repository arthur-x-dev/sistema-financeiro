package com.fintrack.transactions.api;

import com.fintrack.shared.openapi.Problema;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/transfers}: o dono vem só do {@link Principal}. Não há leitura do par, e por isso a criação não manda
 * {@code Location}; cada perna se lê e se apaga como transação.
 */
@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    private static final String PROBLEMA = "application/problem+json";

    private final CreateTransfer transferencia;

    public TransferController(CreateTransfer transferencia) {
        this.transferencia = transferencia;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "criarTransferencia", summary = "openapi.transferencias.criar.resumo",
            description = "openapi.transferencias.criar.descricao", security = @SecurityRequirement(name = "bearer"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = CreateTransferRequest.class),
                            examples = @ExampleObject(name = "transferencia", value = EXEMPLO_CRIACAO))))
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "openapi.transferencias.criar.201",
                content = @Content(mediaType = "application/json",
                        schema = @Schema(implementation = TransferResponse.class),
                        examples = @ExampleObject(name = "par", value = EXEMPLO))),
        @ApiResponse(responseCode = "400", description = "openapi.transferencias.criar.400",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "401", description = "openapi.eu.401",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class))),
        @ApiResponse(responseCode = "409", description = "openapi.transferencias.criar.409",
                content = @Content(mediaType = PROBLEMA, schema = @Schema(implementation = Problema.class)))
    })
    TransferResponse criar(Principal quem, @Valid @RequestBody CreateTransferRequest pedido, HttpServletRequest http) {
        return TransferResponse.de(transferencia.transfer(new CreateTransfer.Command(
                UUID.fromString(quem.getName()), pedido.fromAccountId(), pedido.toAccountId(), pedido.amount(),
                pedido.bookedAt(), pedido.description(), http.getRemoteAddr())));
    }

    private static final String EXEMPLO_CRIACAO = """
            {"fromAccountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b",
             "toAccountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d",
             "amount": {"amount": "250.00", "currency": "BRL"}, "bookedAt": "2026-01-10T12:00:00Z",
             "description": "Reserva mensal"}""";

    private static final String EXEMPLO = """
            {"transferGroupId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e",
             "debit": {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5f",
              "accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "amount": {"amount": "250.00", "currency": "BRL"},
              "direction": "DEBIT", "status": "POSTED", "bookedAt": "2026-01-10T12:00:00Z",
              "description": "Reserva mensal", "categoryId": "01940000-0000-7000-8000-000000000017",
              "categorySource": "USER", "origin": "MANUAL", "international": false, "version": 0,
              "createdAt": "2026-01-15T12:00:00Z", "tags": [],
              "transferGroupId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e"},
             "credit": {"id": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a60",
              "accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d", "amount": {"amount": "250.00", "currency": "BRL"},
              "direction": "CREDIT", "status": "POSTED", "bookedAt": "2026-01-10T12:00:00Z",
              "description": "Reserva mensal", "categoryId": "01940000-0000-7000-8000-000000000017",
              "categorySource": "USER", "origin": "MANUAL", "international": false, "version": 0,
              "createdAt": "2026-01-15T12:00:00Z", "tags": [],
              "transferGroupId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5e"}}""";
}
