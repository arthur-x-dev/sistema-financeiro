package com.fintrack.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.BancoDescartavel;
import com.fintrack.testsupport.IntegrationTest;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** ADR-0002 4.5 itens 1 e 5 e ADR-0001 Fase 0: Flyway do zero, esquema validado, clean desligado. */
@IntegrationTest
@Tag("migracao")
class MigrationsDoZeroIT {

    @Autowired
    Flyway flyway;

    @Autowired
    Environment ambiente;

    @Autowired
    DataSource dataSourceDoContexto;

    private static int quantidadeDeArquivos() throws IOException {
        return new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql").length;
    }

    @Test
    void deve_aplicar_todas_as_migrations_em_ordem_quando_o_banco_esta_vazio() throws IOException {
        // dado
        var fonte = BancoDescartavel.vazio();

        // quando
        Flyway.configure().dataSource(fonte).locations("classpath:db/migration").cleanDisabled(true).load().migrate();

        // então
        Flyway sobre = Flyway.configure().dataSource(fonte).locations("classpath:db/migration").load();
        MigrationInfo[] aplicadas = sobre.info().applied();
        assertThat(quantidadeDeArquivos()).isGreaterThanOrEqualTo(1);
        assertThat(aplicadas).hasSize(quantidadeDeArquivos()).allSatisfy(m -> assertThat(m.getState().isApplied()).isTrue());
        assertThat(sobre.info().pending()).isEmpty();
        List<Integer> versoes = new ArrayList<>();
        for (MigrationInfo m : aplicadas) {
            versoes.add(Integer.parseInt(m.getVersion().getVersion()));
        }
        assertThat(versoes).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void deve_ter_so_tabelas_de_infraestrutura_quando_aplica_apenas_a_v1() throws SQLException {
        // dado e quando
        var fonte = BancoDescartavel.migradoAte("1");

        // então: V1 é vazia de domínio: só o histórico do Flyway, shedlock e outbox_events
        assertThat(tabelas(fonte)).containsExactly("flyway_schema_history", "outbox_events", "shedlock");
    }

    @Test
    void deve_subir_o_contexto_com_ddl_auto_validate_e_banco_migrado_quando_inicia_a_aplicacao() {
        // então
        assertThat(ambiente.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).isNotEmpty();
    }

    @Test
    void deve_lancar_excecao_quando_flyway_clean_e_chamado_com_clean_desabilitado() throws SQLException {
        // dado
        assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();
        int antes = contarMigrationsAplicadas();

        // quando e então
        assertThatThrownBy(flyway::clean).isInstanceOf(FlywayException.class);
        assertThat(contarMigrationsAplicadas()).isEqualTo(antes);
    }

    private int contarMigrationsAplicadas() throws SQLException {
        try (Connection c = dataSourceDoContexto.getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select count(*) from flyway_schema_history where success")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    static TreeSet<String> tabelas(DataSource fonte) throws SQLException {
        TreeSet<String> nomes = new TreeSet<>();
        try (Connection c = fonte.getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select table_name from information_schema.tables "
                        + "where table_schema = 'public' and table_type = 'BASE TABLE'")) {
            while (rs.next()) {
                nomes.add(rs.getString(1));
            }
        }
        return nomes;
    }
}
