package com.fintrack.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.ContentNegotiationStrategy;
import org.springframework.web.accept.HeaderContentNegotiationStrategy;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Recusa com 406, antes de a rota rodar, o {@code Accept} que ela não sabe atender. O Spring só negocia o tipo ao escrever
 * a resposta: sem isto, o cadastro cria a conta e o login emite a sessão antes do 406. O {@code produces} não substitui,
 * porque deixa passar o charset que o conversor não escreve. Rota que responde sem corpo não olha o {@code Accept}.
 */
class RecusaDeAccept implements HandlerInterceptor {

    private static final String PACOTE_DO_PRODUTO = "com.fintrack.";

    /** O que o conversor de JSON escreve quando a rota não declara {@code produces}. */
    private static final List<MediaType> JSON = List.of(MediaType.APPLICATION_JSON,
            new MediaType("application", "*+json"));

    private final ContentNegotiationStrategy leitor = new HeaderContentNegotiationStrategy();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws HttpMediaTypeNotAcceptableException {
        if (handler instanceof HandlerMethod rota && rota.getBeanType().getName().startsWith(PACOTE_DO_PRODUTO)
                && respondeComCorpo(rota)) {
            List<MediaType> atendidos = atendidos(request);
            if (!atende(leitor.resolveMediaTypes(new ServletWebRequest(request)), atendidos)) {
                throw new HttpMediaTypeNotAcceptableException(atendidos);
            }
        }
        return true;
    }

    private static boolean respondeComCorpo(HandlerMethod rota) {
        ResolvableType tipo = ResolvableType.forMethodReturnType(rota.getMethod());
        Class<?> corpo = HttpEntity.class.isAssignableFrom(tipo.toClass())
                ? tipo.as(HttpEntity.class).getGeneric().resolve() : tipo.toClass();
        return corpo != void.class && corpo != Void.class;
    }

    @SuppressWarnings("unchecked")
    private static List<MediaType> atendidos(HttpServletRequest request) {
        Object declarados = request.getAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
        return declarados == null ? JSON : List.copyOf((Collection<MediaType>) declarados);
    }

    /** Escolhe o tipo como o {@code AbstractMessageConverterMethodProcessor} vai escolher, e confere se ele se escreve. */
    private static boolean atende(List<MediaType> pedidos, List<MediaType> atendidos) {
        List<MediaType> compativeis = new ArrayList<>();
        for (MediaType pedido : pedidos) {
            for (MediaType atendido : atendidos) {
                if (pedido.isCompatibleWith(atendido)) {
                    compativeis.add(pedido.isLessSpecific(atendido) ? atendido.copyQualityValue(pedido) : pedido);
                }
            }
        }
        MimeTypeUtils.sortBySpecificity(compativeis);
        return compativeis.stream().filter(MediaType::isConcrete).findFirst()
                .filter(RecusaDeAccept::escreveOCharset).isPresent();
    }

    private static boolean escreveOCharset(MediaType tipo) {
        Charset charset = tipo.getCharset();
        return charset == null || charset.equals(StandardCharsets.UTF_8);
    }
}
