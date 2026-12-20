package com.fintrack.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

/**
 * Segurança que nega por padrão (ADR-0001 seção 2). Na Fase 0 só a infraestrutura é pública; todo o resto
 * responde 401. Login, JWT e a matriz USER/ADMIN entram na Fase 1.
 *
 * <p>{@code /actuator/**} e {@code /error} ficam liberados na porta da aplicação para que o que não existe lá
 * responda 404 (o Actuator real vive na porta de gestão); o {@code /error} negado viraria 401 no lugar do 404.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain filtros(HttpSecurity http, JsonMapper json) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/swagger-ui.html", "/swagger-ui/**",
                                "/actuator/**", "/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e.authenticationEntryPoint(new NaoAutenticadoEntryPoint(json)));
        return http.build();
    }

    /** Sem usuários: evita o usuário em memória com senha gerada que o Spring Boot criaria e logaria. */
    @Bean
    UserDetailsService semUsuarios() {
        return new InMemoryUserDetailsManager();
    }
}
