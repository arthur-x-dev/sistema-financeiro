package com.fintrack.shared.problem;

import com.fintrack.shared.web.CorrelationIdFilter;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

/**
 * Monta o {@code ProblemDetail} do FinTrack (ADR-0001 seção 2): {@code type = urn:fintrack:problem:<codigo>},
 * {@code title} e {@code detail} das chaves {@code problem.<codigo>.title|detail} do bundle, {@code instance} e
 * {@code correlationId}. Nenhum texto sai de exceção: só do bundle.
 */
@Component
public class FabricaDeProblemas {

    /** Prefixo do {@code type}. */
    public static final String PREFIXO_TIPO = "urn:fintrack:problem:";

    /** Um erro de campo em {@code errors[]}. */
    public record ErroDeCampo(String field, String message) {
    }

    private final MessageSource mensagens;

    public FabricaDeProblemas(MessageSource mensagens) {
        this.mensagens = mensagens;
    }

    public ProblemDetail criar(HttpStatusCode status, String codigo, String instance, Locale locale) {
        ProblemDetail problema = ProblemDetail.forStatus(status);
        problema.setType(URI.create(PREFIXO_TIPO + codigo));
        problema.setTitle(texto("problem." + codigo + ".title", locale));
        problema.setDetail(texto("problem." + codigo + ".detail", locale));
        problema.setInstance(URI.create(instance == null ? "/" : semCaracteresInvalidos(instance)));
        problema.setProperty(CorrelationIdFilter.CHAVE, MDC.get(CorrelationIdFilter.CHAVE));
        return problema;
    }

    public ProblemDetail comErros(HttpStatusCode status, String codigo, String instance, Locale locale,
            List<ErroDeCampo> erros) {
        ProblemDetail problema = criar(status, codigo, instance, locale);
        problema.setProperty("errors", erros);
        return problema;
    }

    public String texto(String chave, Locale locale) {
        return mensagens.getMessage(chave, null, chave, locale);
    }

    /** Corpo como mapa, para quem escreve fora do MVC (filtros de segurança). */
    public Map<String, Object> comoMapa(ProblemDetail problema) {
        Map<String, Object> mapa = new LinkedHashMap<>();
        mapa.put("type", String.valueOf(problema.getType()));
        mapa.put("title", problema.getTitle());
        mapa.put("status", problema.getStatus());
        mapa.put("detail", problema.getDetail());
        mapa.put("instance", String.valueOf(problema.getInstance()));
        Map<String, Object> extras = problema.getProperties();
        if (extras != null) {
            mapa.putAll(extras);
        }
        return mapa;
    }

    private static String semCaracteresInvalidos(String caminho) {
        try {
            return URI.create(caminho).toASCIIString();
        } catch (IllegalArgumentException e) {
            return "/";
        }
    }
}
