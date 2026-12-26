package com.fintrack.security;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.problem.FabricaDeProblemas;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Autentica o pedido pelo {@code Authorization: Bearer}. No contexto, o nome é o id do usuário e cada papel vira
 * {@code ROLE_<papel>}; o {@link AuthenticatedUser} vai nos detalhes, para o logout. As rotas públicas não olham o cabeçalho: quem manda junto um token vencido ainda consegue entrar ou
 * renovar a sessão.
 *
 * <p>Não é um bean: o Spring Boot registraria o filtro também fora da cadeia de segurança.
 */
final class FiltroDoBearer extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(FiltroDoBearer.class);

    /** {@code Bearer} em qualquer caixa e um só token, na forma {@code b64token} da RFC 6750. */
    private static final Pattern BEARER = Pattern.compile("(?i:Bearer) +([A-Za-z0-9._~+/-]+=*)");

    private final Authenticate autenticar;
    private final RequestMatcher publicas;
    private final JsonMapper json;
    private final FabricaDeProblemas fabrica;

    FiltroDoBearer(Authenticate autenticar, RequestMatcher publicas, JsonMapper json, FabricaDeProblemas fabrica) {
        this.autenticar = autenticar;
        this.publicas = publicas;
        this.json = json;
        this.fabrica = fabrica;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return publicas.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
            throws ServletException, IOException {
        String cabecalho = request.getHeader(HttpHeaders.AUTHORIZATION);
        Matcher bearer = BEARER.matcher(cabecalho == null ? "" : cabecalho);
        if (!bearer.matches()) {
            // sem credencial que se entenda: quem responde o 401 é o fim da cadeia
            cadeia.doFilter(request, response);
            return;
        }
        Optional<AuthenticatedUser> usuario;
        try {
            usuario = autenticar.authenticate(bearer.group(1));
        } catch (DataAccessResourceFailureException | TransientDataAccessException | TransactionException e) {
            // 503, e não 401: sem o banco não se sabe se o token foi revogado, e a sessão pode ser boa
            LOG.error("Banco fora do ar ao autenticar o pedido em {}", request.getRequestURI(), e);
            EscritorDeProblema.escrever(json, fabrica, request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    "provider-unavailable");
            return;
        } catch (RuntimeException e) {
            // 500, e não 401: a sessão pode ser boa, e o cliente a jogaria fora
            LOG.error("Falha ao autenticar o pedido em {}", request.getRequestURI(), e);
            EscritorDeProblema.escrever(json, fabrica, request, response, HttpStatus.INTERNAL_SERVER_ERROR, "internal");
            return;
        }
        if (usuario.isEmpty()) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
            EscritorDeProblema.escrever(json, fabrica, request, response, HttpStatus.UNAUTHORIZED, "unauthenticated");
            return;
        }
        SecurityContext contexto = SecurityContextHolder.createEmptyContext();
        contexto.setAuthentication(autenticacaoDe(usuario.get()));
        SecurityContextHolder.setContext(contexto);
        cadeia.doFilter(request, response);
    }

    private static UsernamePasswordAuthenticationToken autenticacaoDe(AuthenticatedUser usuario) {
        List<SimpleGrantedAuthority> papeis = usuario.roles().stream()
                .map(papel -> new SimpleGrantedAuthority("ROLE_" + papel)).toList();
        var autenticacao = UsernamePasswordAuthenticationToken.authenticated(usuario.id().toString(), null, papeis);
        autenticacao.setDetails(usuario);
        return autenticacao;
    }
}
