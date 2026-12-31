package com.fintrack.security;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.shared.problem.FabricaDeProblemas;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Segurança que nega por padrão (ADR-0001 seção 2). Além da infraestrutura, só o cadastro, o login, o refresh, a
 * redefinição de senha e o webhook do provedor são públicos; todo o resto exige o access token no
 * {@code Authorization: Bearer}. Tudo sob {@code /api/v1/admin} exige ainda o papel {@code ADMIN}, em qualquer verbo, exista ou não a rota.
 *
 * <p>{@code /actuator/**} e {@code /error} ficam liberados na porta da aplicação para que o que não existe lá
 * responda 404 (o Actuator real vive na porta de gestão); o {@code /error} negado viraria 401 no lugar do 404.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    /**
     * O que não exige autenticação, num lugar só: a autorização libera e o {@link FiltroDoBearer} não olha a credencial. As
     * rotas de produto são por método e caminho exatos (nada de {@code /auth/**}).
     */
    private static final RequestMatcher PUBLICAS = new OrRequestMatcher(Stream.concat(
            Stream.of("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui.html", "/swagger-ui/**",
                    "/actuator/**", "/error").map(PathPatternRequestMatcher.withDefaults()::matcher),
            Stream.of("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh",
                    "/api/v1/auth/password/forgot", "/api/v1/auth/password/reset",
                    // o provedor não tem token: quem autentica é a assinatura, na própria rota
                    "/api/v1/webhooks/{provider}")
                    .map(rota -> PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, rota)))
            .toArray(RequestMatcher[]::new));

    @Bean
    SecurityFilterChain filtros(HttpSecurity http, JsonMapper json, FabricaDeProblemas fabrica,
            CorsConfigurationSource cors, Authenticate autenticar, Environment ambiente) throws Exception {
        boolean prod = ambiente.acceptsProfiles(Profiles.of("prod"));
        http
                .cors(c -> c.configurationSource(cors))
                .headers(h -> {
                    h.referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER));
                    if (prod) {
                        h.httpStrictTransportSecurity(t -> t.includeSubDomains(true).maxAgeInSeconds(63_072_000));
                    } else {
                        h.httpStrictTransportSecurity(t -> t.disable());
                    }
                })
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(PUBLICAS).permitAll()
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .addFilterBefore(new FiltroDoBearer(autenticar, PUBLICAS, json, fabrica),
                        AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(new NaoAutenticadoEntryPoint(json, fabrica))
                        .accessDeniedHandler(new AcessoNegadoHandler(json, fabrica)));
        return http.build();
    }

    /**
     * CORS fechado por padrão (ADR-0003 regra 6): só as origens EXATAS de {@code fintrack.cors.allowed-origins}
     * (variável {@code FINTRACK_CORS_ALLOWED_ORIGINS}) são liberadas. Lista vazia: nenhuma configuração, nenhum
     * cabeçalho {@code Access-Control-*}.
     */
    @Bean
    CorsConfigurationSource cors(@Value("${fintrack.cors.allowed-origins:}") List<String> origens) {
        UrlBasedCorsConfigurationSource fonte = new UrlBasedCorsConfigurationSource();
        List<String> permitidas = origens.stream().map(String::strip).filter(o -> !o.isEmpty()).toList();
        if (!permitidas.isEmpty()) {
            CorsConfiguration config = new CorsConfiguration();
            config.setAllowedOrigins(permitidas);
            config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
            config.setAllowedHeaders(List.of("Authorization", "Content-Type", "If-Match", "X-Correlation-Id"));
            config.setExposedHeaders(List.of("X-Correlation-Id", "Retry-After", "ETag"));
            config.setAllowCredentials(true);
            config.setMaxAge(3600L);
            fonte.registerCorsConfiguration("/api/**", config);
        }
        return fonte;
    }

    /** Sem usuários: evita o usuário em memória com senha gerada que o Spring Boot criaria e logaria. */
    @Bean
    UserDetailsService semUsuarios() {
        return new InMemoryUserDetailsManager();
    }
}
