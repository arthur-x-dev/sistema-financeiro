package com.fintrack.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Correlation-id da requisição (ADR-0001 seção 2): aceita {@code X-Correlation-Id} só se for UUID (valor livre
 * viraria injeção de log); senão gera um. Vai para o MDC, para o header da resposta e, pelo tratamento de erro,
 * para o {@code ProblemDetail}. Roda antes do Spring Security para cobrir também o 401.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    /** Nome do header da requisição e da resposta. */
    public static final String HEADER = "X-Correlation-Id";

    /** Chave no MDC e nome do campo no corpo de erro. */
    public static final String CHAVE = "correlationId";

    private static final Pattern UUID_CANONICO = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** O id recebido, se for um UUID; senão um novo. */
    public static String idPara(String recebido) {
        return recebido != null && UUID_CANONICO.matcher(recebido).matches()
                ? UUID.fromString(recebido).toString()
                : UUID.randomUUID().toString();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = idPara(request.getHeader(HEADER));
        MDC.put(CHAVE, id);
        response.setHeader(HEADER, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(CHAVE);
        }
    }
}
