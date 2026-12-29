package com.fintrack.shared.problem;

import com.fintrack.shared.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.json.JsonMapper;

/** O erro que nenhuma exceção do MVC descreve: só há o status que o contêiner deu (ADR-0004, C4). */
final class ErroForaDoMvc {

    private ErroForaDoMvc() {
    }

    /** Prepara status e cabeçalhos da resposta e devolve o corpo, que cada chamador escreve do seu jeito. */
    static String preparar(JsonMapper json, FabricaDeProblemas fabrica, HttpServletRequest request,
            HttpServletResponse response, int status, String instance) {
        // o CorrelationIdFilter não roda no conector nem no TRACE, e o MDC já foi limpo quando o despacho começa
        String id = response.getHeader(CorrelationIdFilter.HEADER);
        if (id == null) {
            id = CorrelationIdFilter.idPara(request.getHeader(CorrelationIdFilter.HEADER));
            response.setHeader(CorrelationIdFilter.HEADER, id);
        }
        ProblemDetail problema = fabrica.criar(HttpStatusCode.valueOf(status), codigoDe(status), instance,
                request.getLocale());
        problema.setProperty(CorrelationIdFilter.CHAVE, id);
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        return json.writeValueAsString(fabrica.comoMapa(problema));
    }

    private static String codigoDe(int status) {
        return switch (status) {
            case 404 -> "not-found";
            case 405 -> "method-not-allowed";
            default -> status >= 500 ? "internal" : "request-rejected";
        };
    }
}
