package com.fintrack.testsupport;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Banco novo e vazio, dentro do Postgres singleton, para os testes de migration que partem "do zero" sem depender
 * da ordem dos outros testes (o banco do contexto já foi migrado por quem subiu primeiro).
 */
public final class BancoDescartavel {

    private BancoDescartavel() {
    }

    /** Cria um banco vazio e devolve o DataSource apontando para ele. */
    public static PGSimpleDataSource vazio() {
        String nome = "mig_" + UUID.randomUUID().toString().replace("-", "");
        var pg = Containers.postgres();
        PGSimpleDataSource admin = fonte(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
        try (Connection c = admin.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + nome);
        } catch (SQLException e) {
            throw new IllegalStateException("não consegui criar o banco " + nome, e);
        }
        return fonte("jdbc:postgresql://" + pg.getHost() + ":" + pg.getMappedPort(5432) + "/" + nome,
                pg.getUsername(), pg.getPassword());
    }

    /** Banco novo com as migrations aplicadas até {@code alvo} ({@code "latest"} para todas). */
    public static PGSimpleDataSource migradoAte(String alvo) {
        PGSimpleDataSource fonte = vazio();
        Flyway.configure().dataSource(fonte).locations("classpath:db/migration").cleanDisabled(true)
                .target(alvo).load().migrate();
        return fonte;
    }

    private static PGSimpleDataSource fonte(String url, String usuario, String senha) {
        PGSimpleDataSource f = new PGSimpleDataSource();
        f.setUrl(url);
        f.setUser(usuario);
        f.setPassword(senha);
        return f;
    }
}
