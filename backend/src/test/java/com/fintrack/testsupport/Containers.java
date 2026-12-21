package com.fintrack.testsupport;

import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * Contêineres singleton por JVM (ADR-0002 seção 7): sobem uma vez, servem a todos os contextos e morrem com a JVM
 * (Ryuk). Nunca H2 e nunca repositório mockado em {@code *IT} (P3).
 */
@TestConfiguration(proxyBeanMethods = false)
public class Containers {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Imagens.postgres());
    private static final GenericContainer<?> REDIS = new GenericContainer<>(Imagens.redis()).withExposedPorts(6379);
    private static final RabbitMQContainer RABBITMQ = new RabbitMQContainer(Imagens.rabbitmq());

    static {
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

    /**
     * As conexões dos três contêineres como propriedades, para quem sobe uma aplicação FORA do cache do Spring Test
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
                Map.entry("spring.rabbitmq.password", RABBITMQ.getAdminPassword()));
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

    @Bean
    @ServiceConnection
    RabbitMQContainer rabbitContainer() {
        return RABBITMQ;
    }
}
