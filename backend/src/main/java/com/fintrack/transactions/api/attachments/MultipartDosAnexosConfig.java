package com.fintrack.transactions.api.attachments;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.PathContainer;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Só o envio de comprovante aceita multipart, e o corpo só é lido quando o controller pede a parte, depois da segurança.
 * O nome {@code multipartResolver} é o que o {@code DispatcherServlet} procura.
 */
@Configuration(proxyBeanMethods = false)
class MultipartDosAnexosConfig {

    @Bean
    MultipartResolver multipartResolver() {
        PathPattern rota = PathPatternParser.defaultInstance.parse("/api/v1/transactions/{id}/attachments");
        StandardServletMultipartResolver resolvedor = new StandardServletMultipartResolver() {
            @Override
            public boolean isMultipart(HttpServletRequest pedido) {
                String caminho = pedido.getRequestURI().substring(pedido.getContextPath().length());
                return "POST".equals(pedido.getMethod()) && rota.matches(PathContainer.parsePath(caminho))
                        && super.isMultipart(pedido);
            }
        };
        resolvedor.setResolveLazily(true);
        return resolvedor;
    }
}
