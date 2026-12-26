package com.fintrack.testsupport;

import org.testcontainers.utility.DockerImageName;

/**
 * Imagens dos serviços de infraestrutura. Postgres, Redis, RabbitMQ e Mailpit DEVEM ser as mesmas do
 * {@code docker-compose.yml} ({@code ImagensSincronizadasTest}, S9 do ADR-0002).
 */
public final class Imagens {

    public static final String POSTGRES = "postgres:16.16-alpine";
    public static final String REDIS = "redis:7.4.12-alpine";
    public static final String RABBITMQ = "rabbitmq:3.13.7-management-alpine";
    /** Só dos testes de resiliência; não está no compose. */
    public static final String TOXIPROXY = "ghcr.io/shopify/toxiproxy:2.12.0";

    /** O SMTP de dev e da suíte, com a API HTTP para conferir o que chegou (M10 do ADR-0002; M-0011). */
    public static final String MAILPIT = "axllent/mailpit:v1.27.11";

    private Imagens() {
    }

    public static DockerImageName postgres() {
        return DockerImageName.parse(POSTGRES).asCompatibleSubstituteFor("postgres");
    }

    public static DockerImageName redis() {
        return DockerImageName.parse(REDIS);
    }

    public static DockerImageName rabbitmq() {
        return DockerImageName.parse(RABBITMQ).asCompatibleSubstituteFor("rabbitmq");
    }

    public static DockerImageName mailpit() {
        return DockerImageName.parse(MAILPIT);
    }

    public static DockerImageName toxiproxy() {
        return DockerImageName.parse(TOXIPROXY);
    }
}
