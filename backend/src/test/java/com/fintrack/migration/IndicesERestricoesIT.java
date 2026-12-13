package com.fintrack.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoDescartavel;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0001 seção 3 e ADR-0002 4.5 item 2: uma asserção por linha da tabela de índices e restrições. Na Fase 0 as
 * únicas tabelas são {@code shedlock} e {@code outbox_events}; cada fase acrescenta as suas linhas aqui.
 */
@Tag("migracao")
class IndicesERestricoesIT {

    private static DataSource banco;

    @BeforeAll
    static void migrarDoZero() {
        banco = BancoDescartavel.migradoAte("latest");
    }

    private static List<Map<String, String>> consulta(String sql) throws SQLException {
        List<Map<String, String>> linhas = new ArrayList<>();
        try (Connection c = banco.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, String> linha = new LinkedHashMap<>();
                for (int i = 1; i <= n; i++) {
                    linha.put(rs.getMetaData().getColumnLabel(i), rs.getString(i));
                }
                linhas.add(linha);
            }
        }
        return linhas;
    }

    private static Map<String, String> colunas(String tabela, String sufixo) throws SQLException {
        Map<String, String> r = new LinkedHashMap<>();
        for (Map<String, String> l : consulta("select column_name, data_type, is_nullable from information_schema.columns "
                + "where table_schema = 'public' and table_name = '" + tabela + "' order by ordinal_position")) {
            r.put(l.get("column_name"), l.get("data_type") + sufixo + (l.get("is_nullable").equals("NO") ? " NOT NULL" : " NULL"));
        }
        return r;
    }

    private static List<String> colunasDaChavePrimaria(String tabela) throws SQLException {
        List<String> nomes = new ArrayList<>();
        for (Map<String, String> l : consulta("select a.attname from pg_constraint c "
                + "join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any(c.conkey) "
                + "where c.contype = 'p' and c.conrelid = 'public." + tabela + "'::regclass order by a.attnum")) {
            nomes.add(l.get("attname"));
        }
        return nomes;
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_outbox_events_e_criada() throws SQLException {
        assertThat(colunas("outbox_events", "")).containsExactly(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("aggregate_type", "text NOT NULL"),
                Map.entry("aggregate_id", "uuid NOT NULL"),
                Map.entry("event_type", "text NOT NULL"),
                Map.entry("payload", "jsonb NOT NULL"),
                Map.entry("occurred_at", "timestamp with time zone NOT NULL"),
                Map.entry("published_at", "timestamp with time zone NULL"));
    }

    @Test
    void deve_ter_id_como_chave_primaria_quando_outbox_events_e_criada() throws SQLException {
        assertThat(colunasDaChavePrimaria("outbox_events")).containsExactly("id");
    }

    @Test
    void deve_ter_indice_parcial_dos_nao_publicados_quando_outbox_events_e_criada() throws SQLException {
        // ADR-0001 seção 3: outbox_events.published_at "índice parcial IS NULL" (o relay lê só o que falta publicar)
        List<Map<String, String>> indices = consulta("select indexdef from pg_indexes "
                + "where schemaname = 'public' and tablename = 'outbox_events'");
        assertThat(indices).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).containsPattern("(?i)WHERE \\(*published_at IS NULL\\)*"));
    }

    @Test
    void deve_seguir_o_esquema_da_biblioteca_quando_shedlock_e_criada() throws SQLException {
        // esquema padrão do ShedLock para JDBC (a tabela não entra no DER do ADR-0001: "segue a biblioteca")
        Map<String, String> colunas = colunas("shedlock", "");
        assertThat(colunas.keySet()).containsExactly("name", "lock_until", "locked_at", "locked_by");
        assertThat(colunas.values()).allSatisfy(tipo -> assertThat(tipo).endsWith("NOT NULL"));
        assertThat(colunasDaChavePrimaria("shedlock")).containsExactly("name");
    }
}
