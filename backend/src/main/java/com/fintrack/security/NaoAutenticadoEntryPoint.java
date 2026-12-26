package com.fintrack.security;

import com.fintrack.shared.problem.FabricaDeProblemas;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.json.JsonMapper;

/**
 * Responde 401 como {@code ProblemDetail} (RFC 7807, ADR-0001 seção 2) a quem chega sem credencial a uma rota
 * protegida: {@code type=urn:fintrack:problem:unauthenticated}, com o {@code correlationId} da requisição. O
 * texto vem do bundle de mensagens.
 */
public class NaoAutenticadoEntryPoint implements AuthenticationEntryPoint {

    /** {@code type} do problema. */
    public static final String TIPO = FabricaDeProblemas.PREFIXO_TIPO + "unauthenticated";

    private final JsonMapper json;

    private final FabricaDeProblemas fabrica;

    public NaoAutenticadoEntryPoint(JsonMapper json, FabricaDeProblemas fabrica) {
        this.json = json;
        this.fabrica = fabrica;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException excecao) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        EscritorDeProblema.escrever(json, fabrica, request, response, HttpStatus.UNAUTHORIZED, "unauthenticated");
    }
}
