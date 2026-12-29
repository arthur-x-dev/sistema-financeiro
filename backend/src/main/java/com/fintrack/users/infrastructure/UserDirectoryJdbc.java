package com.fintrack.users.infrastructure;

import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.users.application.port.in.ListUsers;
import com.fintrack.users.application.port.out.UserDirectory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Todas as contas por JDBC. O SQL é só de constantes: o que vem de fora entra por parâmetro. */
class UserDirectoryJdbc implements UserDirectory {

    // strpos, e não like: %, _ e \ do texto são caracteres comuns. A caixa é a do banco, como no citext
    private static final String FILTRO = " where (cast(? as text) is null or status = cast(? as text)) "
            + "and (cast(? as text) is null or strpos(lower(email::text), lower(cast(? as text))) > 0 "
            + "or strpos(lower(display_name), lower(cast(? as text))) > 0)";

    private static final String BUSCA = "select id, email, display_name, roles, status, created_at from users" + FILTRO
            + " order by ";

    // o desempate é crescente nas duas direções
    private static final String FIM = ", id asc limit ? offset ?";

    private static final String CONTA = "select count(*) from users" + FILTRO;

    private final JdbcTemplate jdbc;

    UserDirectoryJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ListUsers.User> find(String search, ListUsers.Status status, PedidoDePagina page) {
        String filtroDeStatus = nome(status);
        return jdbc.query(consulta(page), UserDirectoryJdbc::usuario, filtroDeStatus, filtroDeStatus, search, search,
                search, page.size(), page.offset());
    }

    @Override
    public long count(String search, ListUsers.Status status) {
        String filtroDeStatus = nome(status);
        return Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class, filtroDeStatus, filtroDeStatus, search,
                search, search));
    }

    private static String consulta(PedidoDePagina page) {
        boolean desc = page.direcao() == PedidoDePagina.Direcao.DESC;
        return switch (page.campo()) {
            case "createdAt" -> desc ? BUSCA + "created_at desc" + FIM : BUSCA + "created_at asc" + FIM;
            case "email" -> desc ? BUSCA + "lower(email::text) desc" + FIM : BUSCA + "lower(email::text) asc" + FIM;
            case "displayName" -> desc ? BUSCA + "lower(display_name) desc" + FIM
                    : BUSCA + "lower(display_name) asc" + FIM;
            default -> throw new IllegalArgumentException("ordem desconhecida");
        };
    }

    private static String nome(ListUsers.Status status) {
        return status == null ? null : status.name();
    }

    private static ListUsers.User usuario(ResultSet rs, int linha) throws SQLException {
        return new ListUsers.User(rs.getObject("id", UUID.class), rs.getString("email"),
                rs.getString("display_name"), List.of((String[]) rs.getArray("roles").getArray()),
                ListUsers.Status.valueOf(rs.getString("status")), rs.getTimestamp("created_at").toInstant());
    }
}
