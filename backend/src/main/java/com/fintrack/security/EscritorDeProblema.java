package com.fintrack.security;

import com.fintrack.shared.problem.FabricaDeProblemas;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

/** Escreve o {@code ProblemDetail} direto na resposta, para os filtros de segurança (fora do Spring MVC). */
final class EscritorDeProblema {

    private EscritorDeProblema() {
    }

    static void escrever(JsonMapper json, FabricaDeProblemas fabrica, HttpServletRequest request,
            HttpServletResponse response, HttpStatus status, String codigo) throws IOException {
        var problema = fabrica.criar(status, codigo, request.getRequestURI(), request.getLocale());
        response.setStatus(status.value());
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), fabrica.comoMapa(problema));
    }
}
