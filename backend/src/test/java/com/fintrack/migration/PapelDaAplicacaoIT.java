package com.fintrack.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.DoisPapeis;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0001 seção 3 e decisão D5 (M-0005): o papel da APLICAÇÃO não tem {@code UPDATE}/{@code DELETE} em
 * {@code audit_log}; as migrations rodam com o DONO. Postgres real (Testcontainers) criado pelo script de
 * {@code docker/postgres/}, que é o mesmo do compose. Permissão negada é SQLSTATE 42501.
 */
@Tag("migracao")
@Tag("lgpd")
class PapelDaAplicacaoIT {

    private static final String PERMISSAO_NEGADA = "42501";

    @BeforeAll
    static void migrarComODono() {
        DoisPapeis.migrar();
    }

    private static UUID inserirComoAplicacao() throws SQLException {
        UUID entidade = UUID.randomUUID();
        try (Connection c = DoisPapeis.comoAplicacao().getConnection();
                PreparedStatement ps = c.prepareStatement("insert into audit_log (action, entity_type, entity_id, "
                        + "occurred_at, details) values ('TESTE_ACAO', 'teste', ?, now(), '{}'::jsonb)")) {
            ps.setObject(1, entidade);
            ps.executeUpdate();
        }
        return entidade;
    }

    private static void comoAplicacao(String sql) throws SQLException {
        try (Connection c = DoisPapeis.comoAplicacao().getConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static String escalar(String sql) throws SQLException {
        try (Connection c = DoisPapeis.comoDono().getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void recusado(String sql) {
        assertThatThrownBy(() -> comoAplicacao(sql)).as(sql).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).as("SQLSTATE de: %s", sql).isEqualTo(PERMISSAO_NEGADA));
    }

    @Test
    void deve_aceitar_insert_e_select_em_audit_log_quando_quem_grava_e_o_papel_da_aplicacao() throws SQLException {
        // quando
        UUID entidade = inserirComoAplicacao();

        // então
        try (Connection c = DoisPapeis.comoAplicacao().getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select count(*) from audit_log where entity_id = '" + entidade + "'")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    void deve_recusar_update_com_permissao_negada_quando_o_papel_da_aplicacao_altera_uma_linha_do_audit_log()
            throws SQLException {
        // dado
        UUID entidade = inserirComoAplicacao();

        // quando e então
        recusado("update audit_log set action = 'ADULTERADA' where entity_id = '" + entidade + "'");
        assertThat(escalar("select action from audit_log where entity_id = '" + entidade + "'")).isEqualTo("TESTE_ACAO");
    }

    @Test
    void deve_recusar_delete_com_permissao_negada_quando_o_papel_da_aplicacao_apaga_uma_linha_do_audit_log()
            throws SQLException {
        // dado
        UUID entidade = inserirComoAplicacao();

        // quando e então
        recusado("delete from audit_log where entity_id = '" + entidade + "'");
        assertThat(escalar("select count(*) from audit_log where entity_id = '" + entidade + "'")).isEqualTo("1");
    }

    @Test
    void deve_recusar_truncate_com_permissao_negada_quando_o_papel_da_aplicacao_esvazia_o_audit_log() {
        // truncate apaga sem passar por DELETE: revogar só UPDATE e DELETE deixaria a trilha apagável
        recusado("truncate table audit_log");
    }

    @Test
    void deve_negar_update_delete_e_truncate_e_dar_insert_e_select_quando_se_consulta_o_catalogo() throws SQLException {
        // o catálogo enxerga também o que o papel herda de PUBLIC ou de outro papel
        String papel = DoisPapeis.PAPEL_DA_APLICACAO;
        for (String privilegio : List.of("UPDATE", "DELETE", "TRUNCATE")) {
            assertThat(escalar("select has_table_privilege('" + papel + "', 'audit_log', '" + privilegio + "')"))
                    .as("%s em audit_log", privilegio).isEqualTo("f");
        }
        for (String privilegio : List.of("INSERT", "SELECT")) {
            assertThat(escalar("select has_table_privilege('" + papel + "', 'audit_log', '" + privilegio + "')"))
                    .as("%s em audit_log", privilegio).isEqualTo("t");
        }
    }

    @Test
    void deve_manter_update_e_delete_nas_outras_tabelas_quando_so_o_audit_log_e_restrito() throws SQLException {
        // o papel não é "somente leitura": a aplicação precisa de DML no resto do esquema
        UUID id = UUID.randomUUID();
        comoAplicacao("insert into outbox_events (id, aggregate_type, aggregate_id, event_type, payload, occurred_at) "
                + "values ('" + id + "', 'teste', '" + UUID.randomUUID() + "', 'teste', '{}'::jsonb, now())");
        comoAplicacao("update outbox_events set published_at = now() where id = '" + id + "'");
        comoAplicacao("delete from outbox_events where id = '" + id + "'");
        comoAplicacao("insert into shedlock (name, lock_until, locked_at, locked_by) values ('" + id + "', now(), now(), 'teste')");
        comoAplicacao("update shedlock set locked_by = 'outro' where name = '" + id + "'");
        comoAplicacao("delete from shedlock where name = '" + id + "'");
    }

    @Test
    void deve_dar_dml_ao_papel_da_aplicacao_quando_o_dono_cria_uma_tabela_depois() throws SQLException {
        // as migrations seguintes (V3, V4...) não precisam repetir GRANT: o script deixa o privilégio padrão do dono
        String tabela = "zz_futura_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = DoisPapeis.comoDono().getConnection(); Statement s = c.createStatement()) {
            s.execute("create table " + tabela + " (id int primary key, v text)");
            try {
                comoAplicacao("insert into " + tabela + " values (1, 'a')");
                comoAplicacao("update " + tabela + " set v = 'b'");
                comoAplicacao("delete from " + tabela);
            } finally {
                s.execute("drop table " + tabela);
            }
        }
    }

    @Test
    void deve_ser_um_papel_comum_que_nao_e_dono_nem_membro_do_dono_quando_o_catalogo_e_lido() throws SQLException {
        // dono ou membro do dono apagaria a restrição com um GRANT; superusuário a ignoraria
        assertThat(escalar("select rolcanlogin from pg_roles where rolname = 'fintrack_app'")).isEqualTo("t");
        for (String atributo : List.of("rolsuper", "rolcreaterole", "rolcreatedb", "rolreplication", "rolbypassrls")) {
            assertThat(escalar("select " + atributo + " from pg_roles where rolname = 'fintrack_app'"))
                    .as(atributo).isEqualTo("f");
        }
        assertThat(escalar("select pg_has_role('fintrack_app', '" + DoisPapeis.dono() + "', 'member')")).isEqualTo("f");
        List<String> donos = new ArrayList<>();
        try (Connection c = DoisPapeis.comoDono().getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select distinct tableowner from pg_tables where schemaname = 'public'")) {
            while (rs.next()) {
                donos.add(rs.getString(1));
            }
        }
        assertThat(donos).containsExactly(DoisPapeis.dono());
    }

    @Test
    void deve_recusar_ddl_com_permissao_negada_quando_o_papel_da_aplicacao_tenta_mexer_no_esquema() {
        recusado("drop table audit_log");
        recusado("alter table audit_log disable trigger all");
        recusado("create table zz_ddl_da_aplicacao (id int)");
    }

    @Test
    void deve_registrar_o_dono_e_nao_a_aplicacao_como_autor_das_migrations_quando_o_flyway_roda() throws SQLException {
        // D5: spring.flyway.user separado; o histórico guarda quem aplicou
        List<String> autores = new ArrayList<>();
        try (Connection c = DoisPapeis.comoDono().getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select distinct installed_by from flyway_schema_history")) {
            while (rs.next()) {
                autores.add(rs.getString(1));
            }
        }
        assertThat(autores).containsExactly(DoisPapeis.dono());
        assertThat(DoisPapeis.dono()).isNotEqualTo(DoisPapeis.PAPEL_DA_APLICACAO);
    }

    @Test
    void deve_rodar_o_script_de_novo_sem_erro_e_sem_perder_a_restricao_quando_o_volume_ja_existe() throws Exception {
        // o initdb só roda em volume vazio: num volume antigo o script tem de poder ser aplicado à mão (e de novo) sem quebrar.
        // Postgres PRÓPRIO: o script termina com um revoke em audit_log, e reaplicá-lo no singleton de DoisPapeis faria a
        // restrição passar a vir do script, escondendo a V2 dos demais testes (a ordem dos métodos é aleatória).
        java.nio.file.Path pasta = com.fintrack.testsupport.Repo.doRepositorio("docker/postgres");
        List<String> scripts;
        try (var arquivos = java.nio.file.Files.list(pasta)) {
            scripts = arquivos.filter(java.nio.file.Files::isRegularFile).map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".sh")).sorted().toList();
        }
        assertThat(scripts).as("script .sh em docker/postgres").isNotEmpty();

        try (var proprio = new org.testcontainers.postgresql.PostgreSQLContainer(com.fintrack.testsupport.Imagens.postgres())
                .withEnv("POSTGRES_APP_PASSWORD", DoisPapeis.SENHA_DA_APLICACAO)
                .withFileSystemBind(pasta.toAbsolutePath().toString(), "/docker-entrypoint-initdb.d",
                        org.testcontainers.containers.BindMode.READ_ONLY)) {
            proprio.start();
            var dono = fonte(proprio, proprio.getUsername(), proprio.getPassword());
            var app = fonte(proprio, DoisPapeis.PAPEL_DA_APLICACAO, DoisPapeis.SENHA_DA_APLICACAO);
            org.flywaydb.core.Flyway.configure().dataSource(dono).locations("classpath:db/migration").cleanDisabled(true)
                    .load().migrate();

            for (String nome : scripts) {
                var resultado = proprio.execInContainer("sh", "/docker-entrypoint-initdb.d/" + nome);
                assertThat(resultado.getExitCode()).as("%s: %s%s", nome, resultado.getStdout(), resultado.getStderr())
                        .isZero();
            }

            // então: o papel continua entrando com a mesma senha, com INSERT e sem UPDATE/DELETE
            try (Connection c = app.getConnection(); Statement s = c.createStatement()) {
                s.execute("insert into audit_log (action, entity_type, entity_id, occurred_at, details) "
                        + "values ('TESTE_ACAO', 'teste', '" + UUID.randomUUID() + "', now(), '{}'::jsonb)");
                for (String sql : List.of("update audit_log set action = 'ADULTERADA'", "delete from audit_log")) {
                    assertThatThrownBy(() -> s.execute(sql)).as(sql).isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getSQLState()).as("SQLSTATE de: %s", sql).isEqualTo(PERMISSAO_NEGADA));
                }
            }
        }
    }

    @Test
    void deve_revogar_update_delete_e_truncate_pela_propria_v2_quando_o_papel_ja_os_recebeu_por_privilegio_padrao()
            throws Exception {
        // Postgres PRÓPRIO e SEM reaplicar o script: o revoke final do script esconderia a V2. O script só concede DML
        // (sem TRUNCATE), então para provar o revoke da V2 o papel precisa ter recebido tudo ANTES de a tabela nascer.
        java.nio.file.Path pasta = com.fintrack.testsupport.Repo.doRepositorio("docker/postgres");
        try (var proprio = new org.testcontainers.postgresql.PostgreSQLContainer(com.fintrack.testsupport.Imagens.postgres())
                .withEnv("POSTGRES_APP_PASSWORD", DoisPapeis.SENHA_DA_APLICACAO)
                .withFileSystemBind(pasta.toAbsolutePath().toString(), "/docker-entrypoint-initdb.d",
                        org.testcontainers.containers.BindMode.READ_ONLY)) {
            proprio.start();
            var dono = fonte(proprio, proprio.getUsername(), proprio.getPassword());
            var app = fonte(proprio, DoisPapeis.PAPEL_DA_APLICACAO, DoisPapeis.SENHA_DA_APLICACAO);
            try (Connection c = dono.getConnection(); Statement s = c.createStatement()) {
                s.execute("alter default privileges in schema public grant all on tables to fintrack_app");
            }
            org.flywaydb.core.Flyway.configure().dataSource(dono).locations("classpath:db/migration").cleanDisabled(true)
                    .load().migrate();

            try (Connection c = dono.getConnection(); Statement s = c.createStatement()) {
                for (String privilegio : List.of("UPDATE", "DELETE", "TRUNCATE")) {
                    try (ResultSet rs = s.executeQuery("select has_table_privilege('fintrack_app', 'audit_log', '"
                            + privilegio + "')")) {
                        rs.next();
                        assertThat(rs.getString(1)).as("%s em audit_log depois da V2", privilegio).isEqualTo("f");
                    }
                }
            }
            try (Connection c = app.getConnection(); Statement s = c.createStatement()) {
                s.execute("insert into audit_log (action, entity_type, entity_id, occurred_at, details) "
                        + "values ('TESTE_ACAO', 'teste', '" + UUID.randomUUID() + "', now(), '{}'::jsonb)");
                for (String sql : List.of("update audit_log set action = 'ADULTERADA'", "delete from audit_log",
                        "truncate table audit_log")) {
                    assertThatThrownBy(() -> s.execute(sql)).as(sql).isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getSQLState()).as("SQLSTATE de: %s", sql).isEqualTo(PERMISSAO_NEGADA));
                }
            }
        }
    }

    private static org.postgresql.ds.PGSimpleDataSource fonte(org.testcontainers.postgresql.PostgreSQLContainer pg,
            String usuario, String senha) {
        var f = new org.postgresql.ds.PGSimpleDataSource();
        f.setUrl(pg.getJdbcUrl());
        f.setUser(usuario);
        f.setPassword(senha);
        return f;
    }
}
