package com.fintrack.security;

import com.fintrack.shared.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.json.JsonMapper;

/**
 * Responde 401 como {@code ProblemDetail} (RFC 7807, ADR-0001 seção 2) a quem chega sem credencial a uma rota
 * protegida: {@code type=urn:fintrack:problem:unauthenticated}, com o {@code correlationId} da requisição.
 */
public class NaoAutenticadoEntryPoint implements AuthenticationEntryPoint {

    /** {@code type} do problema. */
    public static final String TIPO = "urn:fintrack:problem:unauthenticated";

    private final JsonMapper json;

    public NaoAutenticadoEntryPoint(JsonMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException excecao) throws IOException {
        Map<String, Object> problema = new LinkedHashMap<>();
        problema.put("type", TIPO);
        problema.put("title", "Não autenticado");
        problema.put("status", HttpStatus.UNAUTHORIZED.value());
        problema.put("detail", "É preciso se autenticar para acessar este recurso.");
        problema.put("instance", request.getRequestURI());
        problema.put(CorrelationIdFilter.CHAVE, MDC.get(CorrelationIdFilter.CHAVE));

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), problema);
    }
}
