package com.fintrack.security;

import com.fintrack.shared.problem.FabricaDeProblemas;
import java.util.List;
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
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Segurança que nega por padrão (ADR-0001 seção 2). Além da infraestrutura, só o cadastro, o login, o
 * refresh e a redefinição de senha são públicos; todo o resto responde 401. A validação do bearer (M-0029) e a matriz USER/ADMIN ainda não entraram.
 *
 * <p>{@code /actuator/**} e {@code /error} ficam liberados na porta da aplicação para que o que não existe lá
 * responda 404 (o Actuator real vive na porta de gestão); o {@code /error} negado viraria 401 no lugar do 404.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain filtros(HttpSecurity http, JsonMapper json, FabricaDeProblemas fabrica,
            CorsConfigurationSource cors, Environment ambiente) throws Exception {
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
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/swagger-ui.html", "/swagger-ui/**",
                                "/actuator/**", "/error").permitAll()
                        // estas rotas são públicas só por método e rota (nada de /auth/**)
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/password/forgot",
                                "/api/v1/auth/password/reset").permitAll()
                        .anyRequest().authenticated())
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
            config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Correlation-Id"));
            config.setExposedHeaders(List.of("X-Correlation-Id", "Retry-After"));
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
