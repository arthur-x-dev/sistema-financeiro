package com.fintrack.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Contexto completo contra Postgres, Redis e RabbitMQ reais (Testcontainers singleton) e {@link TestClock}.
 * A porta de gestão sobe aleatória para o teste não colidir com nada; {@code @Transactional} é proibido aqui.
 * Sem {@code classes=}: o Spring acha o {@code @SpringBootApplication} subindo os pacotes a partir do teste, e a suíte
 * de infraestrutura compila antes de a aplicação existir.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import({Containers.class, RelogioDeTeste.class})
public @interface IntegrationTest {
}
