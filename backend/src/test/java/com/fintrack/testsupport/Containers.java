package com.fintrack.testsupport;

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
