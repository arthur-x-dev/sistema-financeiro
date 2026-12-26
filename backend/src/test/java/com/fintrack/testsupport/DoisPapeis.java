package com.fintrack.testsupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.BindMode;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Postgres com os dois papéis da decisão D5 (M-0005): o DONO, que roda o Flyway, e o papel RESTRITO da aplicação
 * ({@value #PAPEL_DA_APLICACAO}), sem {@code UPDATE}/{@code DELETE} em {@code audit_log}. O papel nasce pelo MESMO
 * script de {@code docker/postgres/} que o compose monta em {@code /docker-entrypoint-initdb.d}, com a senha em
 * {@code POSTGRES_APP_PASSWORD}: a suíte exercita o script de verdade, não uma cópia dele.
 *
 * <p>Singleton por JVM e separado do {@link Containers#postgres()}: aquele continua com um papel só (o dono), de modo
 * que as demais {@code *IT} e o teste "migration sem o papel existir" não mudam.
 */
public final class DoisPapeis {

    /** Nome fixo do papel da aplicação (as migrations o citam; só a senha varia por ambiente). */
    public static final String PAPEL_DA_APLICACAO = "fintrack_app";

    /** Senha do papel da aplicação neste contêiner (valor de teste). */
    public static final String SENHA_DA_APLICACAO = "test-senha-do-papel-da-aplicacao";

    private static final PostgreSQLContainer POSTGRES = iniciar();

    private DoisPapeis() {
    }

    private static PostgreSQLContainer iniciar() {
        Path scripts = Repo.doRepositorio("docker/postgres");
        boolean temScript = false;
        if (Files.isDirectory(scripts)) {
            try (Stream<Path> arquivos = Files.list(scripts)) {
                temScript = arquivos.anyMatch(Files::isRegularFile);
            } catch (IOException e) {
                throw new IllegalStateException("não consegui listar " + scripts, e);
            }
        }
        if (!temScript) {
            // sem isto o Docker criaria docker/postgres como diretório do root dentro do repositório
            throw new IllegalStateException("docker/postgres/ sem o script de criação do papel da aplicação (M-0005, D5)");
        }
        PostgreSQLContainer pg = new PostgreSQLContainer(Imagens.postgres())
                .withEnv("POSTGRES_APP_PASSWORD", SENHA_DA_APLICACAO)
                .withFileSystemBind(scripts.toAbsolutePath().toString(), "/docker-entrypoint-initdb.d", BindMode.READ_ONLY);
        pg.start();
        return pg;
    }

    public static PostgreSQLContainer postgres() {
        return POSTGRES;
    }

    /** Nome do papel dono (o do contêiner), o que roda o Flyway. */
    public static String dono() {
        return POSTGRES.getUsername();
    }

    /** Conexão do dono. */
    public static PGSimpleDataSource comoDono() {
        return fonte(POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    /** Conexão do papel restrito da aplicação. */
    public static PGSimpleDataSource comoAplicacao() {
        return fonte(PAPEL_DA_APLICACAO, SENHA_DA_APLICACAO);
    }

    /** Aplica todas as migrations COM O DONO; idempotente. */
    public static void migrar() {
        Flyway.configure().dataSource(comoDono()).locations("classpath:db/migration").cleanDisabled(true).load().migrate();
    }

    /**
     * Aponta um contexto Spring para este contêiner: o datasource usa o papel da aplicação e o Flyway usa o dono
     * ({@code spring.flyway.url/user/password}); Redis e RabbitMQ vêm dos singletons de {@link Containers}.
     */
    public static void registrar(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", () -> PAPEL_DA_APLICACAO);
        r.add("spring.datasource.password", () -> SENHA_DA_APLICACAO);
        r.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        r.add("spring.flyway.user", POSTGRES::getUsername);
        r.add("spring.flyway.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", () -> Containers.redis().getHost());
        r.add("spring.data.redis.port", () -> Containers.redis().getMappedPort(6379));
        r.add("spring.rabbitmq.host", () -> Containers.rabbitmq().getHost());
        r.add("spring.rabbitmq.port", () -> Containers.rabbitmq().getAmqpPort());
        r.add("spring.rabbitmq.username", () -> Containers.rabbitmq().getAdminUsername());
        r.add("spring.rabbitmq.password", () -> Containers.rabbitmq().getAdminPassword());
        r.add("spring.mail.host", () -> Containers.mailpit().getHost());
        r.add("spring.mail.port", () -> Containers.mailpit().getMappedPort(1025));
    }

    private static PGSimpleDataSource fonte(String usuario, String senha) {
        PGSimpleDataSource f = new PGSimpleDataSource();
        f.setUrl(POSTGRES.getJdbcUrl());
        f.setUser(usuario);
        f.setPassword(senha);
        return f;
    }
}
