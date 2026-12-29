package com.fintrack.shared.problem;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.web.HttpRequestHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Despacho de erro do contêiner (firewall, filtro, {@code TRACE}), no lugar do {@code BasicErrorController}. Escreve
 * direto na resposta: negociar o {@code Accept} aqui trocaria o erro por um 406. É um {@code HttpRequestHandler} porque
 * atende qualquer método, inclusive o que o firewall recusou, e não entra no OpenAPI.
 */
class ControladorDeErro implements ErrorController, HttpRequestHandler {

    private final JsonMapper json;

    private final FabricaDeProblemas fabrica;

    ControladorDeErro(JsonMapper json, FabricaDeProblemas fabrica) {
        this.json = json;
        this.fabrica = fabrica;
    }

    @Override
    public void handleRequest(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // sem os atributos do contêiner é um pedido direto: o endereço não existe
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer codigo
                ? codigo : HttpStatus.NOT_FOUND.value();
        String caminho = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String original
                ? original : request.getRequestURI();
        // o que vem depois do ';' é parâmetro de caminho, onde pode vir o id de sessão
        String corpo = ErroForaDoMvc.preparar(json, fabrica, request, response, status, caminho.split(";", 2)[0]);
        response.getOutputStream().write(corpo.getBytes(StandardCharsets.UTF_8));
    }
}
