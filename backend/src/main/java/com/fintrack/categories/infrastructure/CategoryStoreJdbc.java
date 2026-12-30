package com.fintrack.categories.infrastructure;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Persistência de {@code categories} por JDBC, na transação de quem chama. O SQL é só de constantes. O índice único não
 * enxerga o nome do sistema contra o da pessoa: quem confere é o {@code not exists} da própria escrita, sem corrida
 * porque as do sistema só mudam por migration.
 */
class CategoryStoreJdbc implements CategoryStore {

    private static final String COLUNAS = "id, name, kind, parent_id, user_id is null as system, version";

    private static final String BUSCA = "select " + COLUNAS + " from categories "
            + "where id = ? and deleted_at is null and (user_id = ? or user_id is null)";

    private static final String TRAVA_DA_PESSOA = "select " + COLUNAS + " from categories "
            + "where id = ? and user_id = ? and deleted_at is null for update";

    // for share: a do sistema não é excluída, e uma trava exclusiva enfileiraria todas as pessoas
    private static final String TRAVA_DO_SISTEMA = "select " + COLUNAS + " from categories "
            + "where id = ? and user_id is null and deleted_at is null for share";

    private static final String PARTILHA = BUSCA + " for share";

    private static final String INSERE = "insert into categories (id, user_id, parent_id, name, kind, created_at, "
            + "updated_at, created_by, version) "
            + "select ?, ?, cast(? as uuid), ?, ?, cast(? as timestamptz), cast(? as timestamptz), ?, 0 "
            + "where not exists (select 1 from categories where user_id is null and deleted_at is null "
            + "and parent_id is not distinct from cast(? as uuid) and lower(name) = lower(cast(? as text)))";

    private static final String RENOMEIA = "update categories c set name = ?, updated_at = ?, version = c.version + 1 "
            + "where c.id = ? and c.user_id = ? and c.version = ? and c.deleted_at is null "
            + "and not exists (select 1 from categories s where s.user_id is null and s.deleted_at is null "
            + "and s.parent_id is not distinct from c.parent_id and lower(s.name) = lower(cast(? as text))) "
            + "returning " + COLUNAS;

    private static final String EXCLUI = "update categories set deleted_at = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and deleted_at is null";

    private static final String TEM_FILHA = "select exists (select 1 from categories "
            + "where parent_id = ? and user_id = ? and deleted_at is null)";

    private static final String FILTRO = " from categories where (user_id = ? or user_id is null) "
            + "and deleted_at is null and (cast(? as text) is null or kind = cast(? as text))";

    private static final String PAGINA_CRESCENTE = "select " + COLUNAS + FILTRO
            + " order by lower(name) asc, id asc limit ? offset ?";

    // o desempate é crescente nas duas direções
    private static final String PAGINA_DECRESCENTE = "select " + COLUNAS + FILTRO
            + " order by lower(name) desc, id asc limit ? offset ?";

    private static final String TOTAL = "select count(*)" + FILTRO;

    private final JdbcTemplate jdbc;

    CategoryStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Category> find(UUID user, UUID id) {
        return jdbc.query(BUSCA, CategoryStoreJdbc::categoria, id, user).stream().findFirst();
    }

    @Override
    public Optional<Category> lock(UUID user, UUID id) {
        return jdbc.query(TRAVA_DA_PESSOA, CategoryStoreJdbc::categoria, id, user).stream().findFirst()
                .or(() -> jdbc.query(TRAVA_DO_SISTEMA, CategoryStoreJdbc::categoria, id).stream().findFirst());
    }

    @Override
    public Optional<Category> share(UUID user, UUID id) {
        return jdbc.query(PARTILHA, CategoryStoreJdbc::categoria, id, user).stream().findFirst();
    }

    @Override
    public void insert(UUID user, Category category, Instant when) {
        Timestamp quando = Timestamp.from(when);
        int gravadas;
        try {
            gravadas = jdbc.update(INSERE, category.id(), user, category.parentId(), category.name(),
                    category.kind().name(), quando, quando, user, category.parentId(), category.name());
        } catch (DuplicateKeyException e) {
            throw new ConflitoException();
        }
        if (gravadas == 0) {
            throw new ConflitoException();
        }
    }

    @Override
    public Optional<Category> rename(UUID user, UUID id, long version, String name, Instant when) {
        try {
            return jdbc.query(RENOMEIA, CategoryStoreJdbc::categoria, name, Timestamp.from(when), id, user, version,
                    name).stream().findFirst();
        } catch (DuplicateKeyException e) {
            throw new ConflitoException();
        }
    }

    @Override
    public void delete(UUID user, UUID id, Instant when) {
        Timestamp quando = Timestamp.from(when);
        jdbc.update(EXCLUI, quando, quando, id, user);
    }

    @Override
    public boolean hasChildren(UUID user, UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(TEM_FILHA, Boolean.class, id, user));
    }

    @Override
    public List<Category> page(UUID user, Category.Kind kind, PedidoDePagina page) {
        String tipo = nome(kind);
        String consulta = page.direcao() == PedidoDePagina.Direcao.DESC ? PAGINA_DECRESCENTE : PAGINA_CRESCENTE;
        return jdbc.query(consulta, CategoryStoreJdbc::categoria, user, tipo, tipo, page.size(), page.offset());
    }

    @Override
    public long count(UUID user, Category.Kind kind) {
        String tipo = nome(kind);
        return Objects.requireNonNull(jdbc.queryForObject(TOTAL, Long.class, user, tipo, tipo));
    }

    private static String nome(Category.Kind kind) {
        return kind == null ? null : kind.name();
    }

    private static Category categoria(ResultSet rs, int linha) throws SQLException {
        return new Category(rs.getObject("id", UUID.class), rs.getString("name"),
                Category.Kind.valueOf(rs.getString("kind")), rs.getObject("parent_id", UUID.class),
                rs.getBoolean("system"), rs.getLong("version"));
    }
}
