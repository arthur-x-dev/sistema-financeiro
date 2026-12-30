package com.fintrack.shared.problem;

import com.fintrack.shared.paging.PaginacaoInvalidaException;
import com.fintrack.shared.problem.FabricaDeProblemas.ErroDeCampo;
import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.beans.TypeMismatchException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import tools.jackson.core.JacksonException;

/**
 * Traduz toda exceção de {@code /api/v1} para o {@code ProblemDetail} do ADR-0001 seção 2. Os textos vêm do
 * bundle; o texto de exceção (SQL, classe, parser) nunca chega ao corpo, só ao log.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ManipuladorDeProblemas extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ManipuladorDeProblemas.class);

    private final FabricaDeProblemas fabrica;

    private final MessageSource mensagens;

    public ManipuladorDeProblemas(FabricaDeProblemas fabrica, MessageSource mensagens) {
        this.fabrica = fabrica;
        this.mensagens = mensagens;
        setMessageSource(mensagens);
    }

    // ---- exceções do FinTrack e da persistência ---------------------------------------------------------------

    @ExceptionHandler(RecursoNaoEncontradoException.class)
    ResponseEntity<Object> naoEncontrado(RecursoNaoEncontradoException ex, HttpServletRequest req) {
        return resposta(HttpStatus.NOT_FOUND, "not-found", req);
    }

    @ExceptionHandler({ConflitoException.class, ObjectOptimisticLockingFailureException.class,
        OptimisticLockException.class})
    ResponseEntity<Object> conflito(Exception ex, HttpServletRequest req) {
        return resposta(HttpStatus.CONFLICT, "conflict", req);
    }

    @ExceptionHandler(NaoAutenticadoException.class)
    ResponseEntity<Object> naoAutenticado(NaoAutenticadoException ex, HttpServletRequest req) {
        return resposta(HttpStatus.UNAUTHORIZED, "unauthenticated", req);
    }

    @ExceptionHandler(TokenReutilizadoException.class)
    ResponseEntity<Object> tokenReutilizado(TokenReutilizadoException ex, HttpServletRequest req) {
        return resposta(HttpStatus.UNAUTHORIZED, "token-reused", req);
    }

    @ExceptionHandler(AcessoProibidoException.class)
    ResponseEntity<Object> proibido(AcessoProibidoException ex, HttpServletRequest req) {
        return resposta(HttpStatus.FORBIDDEN, "forbidden", req);
    }

    @ExceptionHandler(LimiteExcedidoException.class)
    ResponseEntity<Object> limite(LimiteExcedidoException ex, HttpServletRequest req) {
        ProblemDetail problema = fabrica.criar(HttpStatus.TOO_MANY_REQUESTS, "rate-limited", req.getRequestURI(),
                locale());
        return erro(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.retryAfterEmSegundos()))
                .body(problema);
    }

    @ExceptionHandler(ServicoIndisponivelException.class)
    ResponseEntity<Object> indisponivel(ServicoIndisponivelException ex, HttpServletRequest req) {
        LOG.error("Dependencia fora do ar em {}", req.getRequestURI(), ex);
        return resposta(HttpStatus.SERVICE_UNAVAILABLE, "provider-unavailable", req);
    }

    @ExceptionHandler(ConteudoGrandeException.class)
    ResponseEntity<Object> grandeDemais(ConteudoGrandeException ex, HttpServletRequest req) {
        return resposta(HttpStatus.CONTENT_TOO_LARGE, "content-too-large", req);
    }

    /** Multipart que não se lê. Sem log: a mensagem da exceção pode levar o que veio no pedido. */
    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Object> multipartIlegivel(MultipartException ex, HttpServletRequest req) {
        return resposta(HttpStatus.BAD_REQUEST, "request-rejected", req);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> negado(AccessDeniedException ex, HttpServletRequest req) {
        Authentication autenticacao = SecurityContextHolder.getContext().getAuthentication();
        if (autenticacao == null || autenticacao instanceof AnonymousAuthenticationToken) {
            // sem credencial é 401, e quem sabe responder isso é o filtro de segurança
            throw ex;
        }
        return resposta(HttpStatus.FORBIDDEN, "forbidden", req);
    }

    @ExceptionHandler(PaginacaoInvalidaException.class)
    ResponseEntity<Object> paginacao(PaginacaoInvalidaException ex, HttpServletRequest req) {
        return validacao(req, List.of(new ErroDeCampo(ex.campo(), texto("validation.paginacao"))));
    }

    @ExceptionHandler(TokenDeRedefinicaoInvalidoException.class)
    ResponseEntity<Object> tokenDeRedefinicao(TokenDeRedefinicaoInvalidoException ex, HttpServletRequest req) {
        return validacao(req, List.of(new ErroDeCampo("token", texto("validation.reset-token"))));
    }

    @ExceptionHandler(CampoInvalidoException.class)
    ResponseEntity<Object> campoInvalido(CampoInvalidoException ex, HttpServletRequest req) {
        return validacao(req, List.of(new ErroDeCampo(ex.campo(), texto(ex.chave()))));
    }

    /** Consulta que o Tomcat não decodifica (%zz, %FF). Sem log: a mensagem da exceção leva o valor recebido. */
    @ExceptionHandler(InvalidParameterException.class)
    ResponseEntity<Object> parametroIlegivel(InvalidParameterException ex, HttpServletRequest req) {
        HttpStatus status = HttpStatus.valueOf(ex.getErrorCode());
        return resposta(status, codigoDe(ex, status), req);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> inesperado(Exception ex, HttpServletRequest req, HttpServletResponse resp) {
        LOG.error("Erro inesperado em {}", req.getRequestURI(), ex);
        if (resp.isCommitted()) {
            return null;
        }
        return resposta(HttpStatus.INTERNAL_SERVER_ERROR, "internal", req);
    }

    // ---- exceções do Spring MVC -------------------------------------------------------------------------------

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<ErroDeCampo> erros = new ArrayList<>();
        for (ObjectError erro : ex.getBindingResult().getAllErrors()) {
            String campo = erro instanceof FieldError fe ? fe.getField() : erro.getObjectName();
            erros.add(new ErroDeCampo(campo, mensagens.getMessage(erro, locale())));
        }
        return validacao(request, erros);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<ErroDeCampo> erros = new ArrayList<>();
        for (ParameterValidationResult resultado : ex.getParameterValidationResults()) {
            if (resultado instanceof ParameterErrors pe) {
                for (FieldError fe : pe.getFieldErrors()) {
                    erros.add(new ErroDeCampo(fe.getField(), mensagens.getMessage(fe, locale())));
                }
            } else {
                String nome = resultado.getMethodParameter().getParameterName();
                resultado.getResolvableErrors().forEach(e -> erros.add(
                        new ErroDeCampo(nome, mensagens.getMessage(e, locale()))));
            }
        }
        return validacao(request, erros);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String campo = "body";
        String chave = "validation.corpo";
        if (ex.getCause() instanceof JacksonException je) {
            String nome = nomeDoCampo(je);
            if (nome != null) {
                campo = nome;
                chave = je instanceof tools.jackson.databind.exc.UnrecognizedPropertyException
                        ? "validation.desconhecido" : "validation.tipo";
            }
        }
        return validacao(request, List.of(new ErroDeCampo(campo, texto(chave))));
    }

    @Override
    protected ResponseEntity<Object> handleMissingServletRequestParameter(MissingServletRequestParameterException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return validacao(request, List.of(new ErroDeCampo(ex.getParameterName(), texto("validation.obrigatorio"))));
    }

    @Override
    protected ResponseEntity<Object> handleServletRequestBindingException(ServletRequestBindingException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (ex instanceof MissingRequestHeaderException h) {
            return validacao(request, List.of(new ErroDeCampo(h.getHeaderName(), texto("validation.obrigatorio"))));
        }
        if (ex instanceof MissingRequestCookieException c) {
            return validacao(request, List.of(new ErroDeCampo(c.getCookieName(), texto("validation.obrigatorio"))));
        }
        return handleExceptionInternal(ex, null, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMissingServletRequestPart(MissingServletRequestPartException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return validacao(request, List.of(new ErroDeCampo(ex.getRequestPartName(), texto("validation.obrigatorio"))));
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String campo = ex instanceof MethodArgumentTypeMismatchException m ? m.getName() : ex.getPropertyName();
        return validacao(request, List.of(new ErroDeCampo(campo == null ? "parametro" : campo,
                texto("validation.tipo"))));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(ex, null, headers, status, request);
    }

    /** Todo o resto que o Spring MVC gera sozinho (404 de rota, 405, 406, 415...) sai no mesmo contrato. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object corpo, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            LOG.error("Erro do servidor em {}", caminho(request), ex);
        }
        if (jaComecou(request)) {
            return null;
        }
        ProblemDetail problema = fabrica.criar(status, codigoDe(ex, status), caminho(request), locale());
        return ResponseEntity.status(status).headers(headers).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problema);
    }

    // ---- apoio ------------------------------------------------------------------------------------------------

    /** Código do catálogo (ADR-0004 seção 3): protocolo por exceção, rota inexistente como 404, o resto pelo genérico. */
    private static String codigoDe(Exception ex, HttpStatusCode status) {
        if (ex instanceof HttpRequestMethodNotSupportedException) {
            return "method-not-allowed";
        }
        if (ex instanceof HttpMediaTypeNotAcceptableException) {
            return "not-acceptable";
        }
        // Fora da rota de envio, quem recusa o multipart grande demais é o Tomcat, ao ler um parâmetro (M-0057).
        if (ex instanceof MaxUploadSizeExceededException || ex instanceof InvalidParameterException
                && status.value() == HttpStatus.CONTENT_TOO_LARGE.value()) {
            return "content-too-large";
        }
        if (ex instanceof HttpMediaTypeNotSupportedException) {
            return "unsupported-media-type";
        }
        if (ex instanceof NoHandlerFoundException || ex instanceof NoResourceFoundException) {
            return "not-found";
        }
        return status.is5xxServerError() ? "internal" : "request-rejected";
    }

    private static String nomeDoCampo(JacksonException je) {
        if (je instanceof tools.jackson.databind.exc.UnrecognizedPropertyException up) {
            return up.getPropertyName();
        }
        List<JacksonException.Reference> caminho = je.getPath();
        for (int i = caminho.size() - 1; i >= 0; i--) {
            String nome = caminho.get(i).getPropertyName();
            if (nome != null) {
                return nome;
            }
        }
        return null;
    }

    /** O tipo já definido: sem ele, o Spring o negocia pelo {@code Accept} e descarta o corpo se não consegue lê-lo. */
    private static ResponseEntity.BodyBuilder erro(HttpStatusCode status) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    private ResponseEntity<Object> resposta(HttpStatus status, String codigo, HttpServletRequest req) {
        return erro(status).body(fabrica.criar(status, codigo, req.getRequestURI(), locale()));
    }

    private ResponseEntity<Object> validacao(HttpServletRequest req, List<ErroDeCampo> erros) {
        return erro(HttpStatus.BAD_REQUEST).body(fabrica.comErros(HttpStatus.BAD_REQUEST, "validation",
                req.getRequestURI(), locale(), erros));
    }

    private ResponseEntity<Object> validacao(WebRequest request, List<ErroDeCampo> erros) {
        return erro(HttpStatus.BAD_REQUEST).body(fabrica.comErros(HttpStatus.BAD_REQUEST, "validation",
                caminho(request), locale(), erros));
    }

    /** O que já saiu não volta: o erro escrito agora seria anexado ao corpo de um 200 (M-0044). */
    private static boolean jaComecou(WebRequest request) {
        HttpServletResponse resposta = request instanceof ServletWebRequest swr ? swr.getResponse() : null;
        return resposta != null && resposta.isCommitted();
    }

    private static String caminho(WebRequest request) {
        return request instanceof ServletWebRequest swr ? swr.getRequest().getRequestURI() : "/";
    }

    private String texto(String chave) {
        return fabrica.texto(chave, locale());
    }

    private static Locale locale() {
        return LocaleContextHolder.getLocale();
    }
}
