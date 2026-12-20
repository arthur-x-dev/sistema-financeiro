package com.fintrack.shared.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cabeçalho do contrato OpenAPI gerado pelo springdoc (snapshot em {@code docs/artifacts/api.yml}). */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    @Bean
    OpenAPI fintrackOpenApi() {
        return new OpenAPI().info(new Info().title("FinTrack API").version("v1"));
    }
}
