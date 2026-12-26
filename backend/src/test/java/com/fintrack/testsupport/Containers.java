package com.fintrack.testsupport;

import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * Contêineres singleton por JVM (ADR-0002 seção 7): sobem uma vez, servem a todos os contextos e morrem com a JVM
 * (Ryuk). Nunca H2 e nunca repositório mockado em {@code *IT} (P3).
 */
@TestConfiguration(proxyBeanMethods = false)
public class Containers {

    /**
     * Um Postgres para a JVM inteira e um pool de 10 por contexto Spring em cache: com o padrão de 100 conexões, a suíte
     * passava ou falhava («too many clients») conforme a ordem sorteada das classes (visto na M-0011).
     */
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Imagens.postgres())
            .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");
    private static final GenericContainer<?> REDIS = new GenericContainer<>(Imagens.redis()).withExposedPorts(6379);
    private static final RabbitMQContainer RABBITMQ = new RabbitMQContainer(Imagens.rabbitmq());

    // a imagem não tem shell: a espera é pela API HTTP, não pela porta vista de dentro
    private static final GenericContainer<?> MAILPIT = new GenericContainer<>(Imagens.mailpit())
            .withExposedPorts(1025, 8025).waitingFor(Wait.forHttp("/api/v1/info").forPort(8025));

    static {
        MAILPIT.start();
        POSTGRES.start();
        REDIS.start();
        RABBITMQ.start();
    }

    public static PostgreSQLContainer postgres() {
        return POSTGRES;
    }

    public static GenericContainer<?> redis() {
        return REDIS;
    }

    public static RabbitMQContainer rabbitmq() {
        return RABBITMQ;
    }

    public static GenericContainer<?> mailpit() {
        return MAILPIT;
    }

    /**
     * As conexões dos três contêineres (e o SMTP do Mailpit) como propriedades, para quem sobe uma aplicação FORA do cache do Spring Test
     * sem registrar os contêineres como beans: fechar um contexto que os tem como bean os PARA, e eles são singletons da
     * JVM (um teste que sobe e fecha a aplicação derrubaria o Postgres dos demais).
     */
    public static Map<String, Object> propriedadesDeConexao() {
        return Map.ofEntries(
                Map.entry("spring.datasource.url", POSTGRES.getJdbcUrl()),
                Map.entry("spring.datasource.username", POSTGRES.getUsername()),
                Map.entry("spring.datasource.password", POSTGRES.getPassword()),
                Map.entry("spring.data.redis.host", REDIS.getHost()),
                Map.entry("spring.data.redis.port", REDIS.getMappedPort(6379)),
                Map.entry("spring.rabbitmq.host", RABBITMQ.getHost()),
                Map.entry("spring.rabbitmq.port", RABBITMQ.getAmqpPort()),
                Map.entry("spring.rabbitmq.username", RABBITMQ.getAdminUsername()),
                Map.entry("spring.rabbitmq.password", RABBITMQ.getAdminPassword()),
                Map.entry("spring.mail.host", MAILPIT.getHost()),
                Map.entry("spring.mail.port", MAILPIT.getMappedPort(1025)));
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return POSTGRES;
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return REDIS;
    }

    /** O Mailpit não tem {@code @ServiceConnection}: o SMTP dos contextos de teste vai por propriedade. */
    @Bean
    DynamicPropertyRegistrar smtpDoMailpit() {
        return registro -> {
            registro.add("spring.mail.host", MAILPIT::getHost);
            registro.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
        };
    }

    @Bean
    @ServiceConnection
    RabbitMQContainer rabbitContainer() {
        return RABBITMQ;
    }
}
