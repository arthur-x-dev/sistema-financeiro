package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.out.ColetorDeDados;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Os dados do usuário: as tabelas e colunas saem do {@code information_schema} a cada coleta, então tabela nova com
 * {@code user_id} entra sozinha. O Postgres monta o JSON de cada tabela. Os nomes vão entre aspas; os valores, só por
 * parâmetro.
 */
public class ColetorDeDadosJdbc implements ColetorDeDados {

    private static final String DONO = "user_id";
    private static final String CONTA = "users";
    private static final String TRILHA = "audit_log";

    private static final String COLUNAS = "select c.table_schema, c.table_name, c.column_name, c.udt_name "
            + "from information_schema.columns c "
            + "join information_schema.tables t using (table_schema, table_name) "
            + "where c.table_schema = current_schema() and t.table_type = 'BASE TABLE' "
            + "order by c.table_name, c.ordinal_position";

    /** Coluna cujo nome contenha um destes não sai, em tabela nenhuma. */
    private static final List<String> SENSIVEIS = List.of("hash", "password", "senha", "secret", "segredo", "token",
            "cifr", "encrypted");

    private final JdbcTemplate jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public ColetorDeDadosJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Coluna(String esquema, String tabela, String nome, String tipo) {

        boolean sai() {
            String minusculo = nome.toLowerCase(Locale.ROOT);
            return !"bytea".equals(tipo) && !"_bytea".equals(tipo)
                    && SENSIVEIS.stream().noneMatch(minusculo::contains)
                    // export dentro de export
                    && !("data_exports".equals(tabela) && "content".equals(minusculo));
        }
    }

    @Override
    public String coletar(UUID usuario) {
        Map<String, List<Coluna>> tabelas = new LinkedHashMap<>();
        jdbc.query(COLUNAS, (rs, linha) -> new Coluna(rs.getString("table_schema"), rs.getString("table_name"),
                        rs.getString("column_name"), rs.getString("udt_name")))
                .forEach(c -> tabelas.computeIfAbsent(c.tabela(), nome -> new ArrayList<>()).add(c));

        StringJoiner export = new StringJoiner(",", "{", "}");
        tabelas.forEach((tabela, colunas) -> {
            if (CONTA.equals(tabela)) {
                export.add(campo(tabela, linhas(colunas, "\"id\" = ?", usuario)));
            } else if (TRILHA.equals(tabela)) {
                // o que a pessoa fez e o que ficou registrado sobre a conta dela
                export.add(campo(tabela, linhas(colunas,
                        "\"actor_user_id\" = ? or (\"entity_type\" = 'user' and \"entity_id\" = ?)",
                        usuario, usuario)));
            } else if (colunas.stream().anyMatch(c -> DONO.equals(c.nome()))) {
                export.add(campo(tabela, linhas(colunas, "\"user_id\" = ?", usuario)));
            }
        });
        return export.toString();
    }

    private String campo(String tabela, String linhas) {
        return json.writeValueAsString(tabela) + ":" + linhas;
    }

    private String linhas(List<Coluna> colunas, String filtro, Object... valores) {
        StringJoiner lista = new StringJoiner(", ");
        colunas.stream().filter(Coluna::sai).forEach(c -> lista.add(citado(c.nome())));
        Coluna primeira = colunas.get(0);
        String sql = "select coalesce(json_agg(\"linha\".*), '[]'::json)::text from (select " + lista + " from "
                + citado(primeira.esquema()) + "." + citado(primeira.tabela()) + " where " + filtro + ") \"linha\"";
        return jdbc.queryForObject(sql, String.class, valores);
    }

    private static String citado(String identificador) {
        return "\"" + identificador.replace("\"", "\"\"") + "\"";
    }
}
