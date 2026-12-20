package com.fintrack.security;

import com.fintrack.shared.problem.FabricaDeProblemas;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.json.JsonMapper;

/** Responde 403 {@code forbidden} como {@code ProblemDetail} quando o filtro de segurança nega o acesso. */
public class AcessoNegadoHandler implements AccessDeniedHandler {

    private final JsonMapper json;

    private final FabricaDeProblemas fabrica;

    public AcessoNegadoHandler(JsonMapper json, FabricaDeProblemas fabrica) {
        this.json = json;
        this.fabrica = fabrica;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException excecao) throws IOException {
        EscritorDeProblema.escrever(json, fabrica, request, response, HttpStatus.FORBIDDEN, "forbidden");
    }
}
