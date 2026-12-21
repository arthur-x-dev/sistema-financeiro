package com.fintrack.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Containers;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * M-0006, o risco da fase medido em vez de suposto: {@code CREATE EXTENSION citext} na V3 exige superusuário? Aqui o dono
 * do banco é um papel COMUM (sem superusuário, sem {@code CREATEROLE}, sem {@code CREATEDB}) e o Flyway migra tudo até a
 * V3 com ele. No compose o dono é {@code POSTGRES_USER}, que é superusuário, então produção não depende disto; o teste
 * existe para que a V3 não ganhe, por descuido, uma exigência que um Postgres gerenciado (dono não super) recusaria.
 */
@Tag("migracao")
class ExtensaoCitextIT {

    @Test
    void deve_migrar_ate_a_v3_e_criar_o_citext_quando_o_dono_do_banco_nao_e_superusuario() throws SQLException {
        // dado: papel comum dono de um banco novo
        String sufixo = UUID.randomUUID().toString().replace("-", "");
        String papel = "test_dono_comum_" + sufixo.substring(0, 12);
        String banco = "mig_citext_" + sufixo.substring(0, 12);
        var pg = Containers.postgres();
        PGSimpleDataSource admin = fonte(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
        try (Connection c = admin.getConnection(); Statement s = c.createStatement()) {
            s.execute("create role " + papel + " login password 'test-dono-comum' nosuperuser nocreatedb nocreaterole");
            s.execute("create database " + banco + " owner " + papel);
        }
        String url = "jdbc:postgresql://" + pg.getHost() + ":" + pg.getMappedPort(5432) + "/" + banco;
        PGSimpleDataSource comoDonoComum = fonte(url, papel, "test-dono-comum");
        try (Connection c = comoDonoComum.getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select rolsuper from pg_roles where rolname = current_user")) {
            rs.next();
            assertThat(rs.getBoolean(1)).as("o dono do teste é papel comum").isFalse();
        }

        // quando
        Flyway.configure().dataSource(comoDonoComum).locations("classpath:db/migration").cleanDisabled(true)
                .target("3").load().migrate();

        // então
        try (Connection c = comoDonoComum.getConnection(); Statement s = c.createStatement()) {
            try (ResultSet rs = s.executeQuery("select count(*) from pg_extension where extname = 'citext'")) {
                rs.next();
                assertThat(rs.getInt(1)).as("extensão citext criada pela V3").isEqualTo(1);
            }
            try (ResultSet rs = s.executeQuery("select 'ANA@EXEMPLO.COM'::citext = 'ana@exemplo.com'::citext")) {
                rs.next();
                assertThat(rs.getBoolean(1)).isTrue();
            }
            try (ResultSet rs = s.executeQuery("select count(*) from information_schema.tables "
                    + "where table_schema = 'public' and table_name in ('users', 'consents')")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(2);
            }
        }
    }

    private static PGSimpleDataSource fonte(String url, String usuario, String senha) {
        PGSimpleDataSource f = new PGSimpleDataSource();
        f.setUrl(url);
        f.setUser(usuario);
        f.setPassword(senha);
        return f;
    }
}
