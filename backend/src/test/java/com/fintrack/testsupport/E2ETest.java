package com.fintrack.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Como {@link IntegrationTest}, mais o {@link ApiClient} injetável nos parâmetros do teste, já com o filtro que
 * valida TODA resposta contra {@code docs/artifacts/api.yml} (ADR-0002 B7).
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import({Containers.class, RelogioDeTeste.class})
@ExtendWith(ApiClientResolver.class)
public @interface E2ETest {
}
