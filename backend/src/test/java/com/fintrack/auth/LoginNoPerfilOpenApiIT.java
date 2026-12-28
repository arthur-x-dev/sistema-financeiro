package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.FintrackApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * M-0007: o perfil {@code openapi} (o do {@code task api:export}) continua subindo sem banco e sem chave do JWT, e o
 * contrato que ele publica traz o login.
 */
@Tag("contrato")
class LoginNoPerfilOpenApiIT {

    @Test
    void deve_subir_sem_banco_e_sem_chave_e_publicar_o_login_quando_o_perfil_e_openapi() throws Exception {
        // prova: a chave não é exigida para gerar o contrato · mata: bean da chave fora do @Profile("!openapi")
        try (ConfigurableApplicationContext app = new SpringApplicationBuilder(FintrackApplication.class)
                .profiles("openapi")
                .web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--management.server.port=0", "--fintrack.jwt.private-key=",
                        "--fintrack.jwt.key-id=", "--spring.mail.host=", "--fintrack.app.base-url=")) {
            String porta = app.getEnvironment().getProperty("local.server.port");

            HttpResponse<String> r = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/v3/api-docs")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.body()).contains("/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/password/forgot",
                    "/api/v1/auth/password/reset", "/api/v1/users/me", "/api/v1/auth/logout",
                    "/api/v1/users/me/password", "/api/v1/users/me/consents",
                    "/api/v1/users/me/consents/{purpose}", "/api/v1/users/me/data-exports",
                    "/api/v1/users/me/data-exports/{id}");
        }
    }
}
