package com.fintrack.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoDescartavel;
import com.fintrack.testsupport.Repo;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0002 4.5 item 3: migration que altera tabela existente roda sobre dados. A primeira é a V16 (M-0056), que
 * acrescenta colunas, restrições e índices a {@code transactions}; a V18 (M-0065) faz o mesmo em {@code accounts}.
 */
@Tag("migracao")
class MigracaoSobreDadosIT {

    private static List<String> linhas(DataSource banco, String sql) throws SQLException {
        List<String> achadas = new ArrayList<>();
        try (Connection c = banco.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                achadas.add(rs.getString(1));
            }
        }
        return achadas;
    }

    @Test
    void deve_preservar_as_transacoes_existentes_ao_chegar_na_v16() throws SQLException {
        // prova: a V16 aplica sobre transações de todo tipo · mata: coluna NOT NULL sem valor; CHECK que as linhas
        // antigas não cumprem; índice único que colide nos nulos; update que mexe no que havia
        DataSource banco = BancoDescartavel.migradoAte("14");
        try (Connection c = banco.getConnection(); Statement s = c.createStatement()) {
            s.execute(Repo.ler(Repo.doRepositorio("backend/src/test/resources/db/dados/V14__transacoes.sql")));
        }
        String foto = "select concat_ws('|', id, user_id, account_id, amount, direction, status, booked_at, "
                + "description, version, deleted_at, transfer_group_id, installment_number) from transactions "
                + "order by id";
        List<String> antes = linhas(banco, foto);
        assertThat(antes).hasSize(6);

        Flyway.configure().dataSource(banco).locations("classpath:db/migration").cleanDisabled(true).load().migrate();

        assertThat(linhas(banco, foto)).isEqualTo(antes);
        assertThat(linhas(banco, "select count(*) from transactions where recurrence_id is null "
                + "and occurrence_date is null")).containsExactly("6");
        assertThat(linhas(banco, "select count(*) from recurrences")).containsExactly("0");
    }

    @Test
    void deve_preservar_as_contas_existentes_e_deixa_las_manuais_ao_chegar_na_v18() throws SQLException {
        // prova: a V18 altera accounts com dado · mata: coluna NOT NULL; default que ligue a conta antiga; update no
        // que havia
        DataSource banco = BancoDescartavel.migradoAte("14");
        try (Connection c = banco.getConnection(); Statement s = c.createStatement()) {
            s.execute(Repo.ler(Repo.doRepositorio("backend/src/test/resources/db/dados/V14__transacoes.sql")));
        }
        String foto = "select concat_ws('|', id, user_id, institution_id, type, name, number_masked, "
                + "opening_balance, balance, balance_updated_at, updated_at, version, deleted_at) from accounts "
                + "order by id";
        List<String> antes = linhas(banco, foto);
        assertThat(antes).hasSize(1);

        Flyway.configure().dataSource(banco).locations("classpath:db/migration").cleanDisabled(true).load().migrate();

        assertThat(linhas(banco, foto)).isEqualTo(antes);
        assertThat(linhas(banco, "select count(*) from accounts where bank_connection_id is null "
                + "and external_id is null")).containsExactly("1");
    }

    @Test
    void deve_preservar_as_transacoes_existentes_como_manuais_ao_chegar_na_v19() throws SQLException {
        // prova: a V19 altera transactions com dado · mata: coluna NOT NULL; CHECK que a linha antiga (manual, apagada,
        // parcela, perna) não cumpre; índice único que colide nos nulos; update no que havia
        DataSource banco = BancoDescartavel.migradoAte("14");
        try (Connection c = banco.getConnection(); Statement s = c.createStatement()) {
            s.execute(Repo.ler(Repo.doRepositorio("backend/src/test/resources/db/dados/V14__transacoes.sql")));
        }
        String foto = "select concat_ws('|', id, user_id, account_id, amount, direction, status, origin, booked_at, "
                + "description, version, updated_at, deleted_at, transfer_group_id, installment_number) "
                + "from transactions order by id";
        List<String> antes = linhas(banco, foto);
        assertThat(antes).hasSize(6);

        Flyway.configure().dataSource(banco).locations("classpath:db/migration").cleanDisabled(true).load().migrate();

        assertThat(linhas(banco, foto)).isEqualTo(antes);
        assertThat(linhas(banco, "select count(*) from transactions where bank_connection_id is null "
                + "and external_id is null and withdrawn_at is null and duplicate_dismissed_at is null"))
                .containsExactly("6");
        assertThat(linhas(banco, "select count(*) from pg_indexes where indexname in "
                + "('ux_transactions_external', 'ux_transactions_file_external')")).containsExactly("2");
    }
}
