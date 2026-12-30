package com.fintrack.categories.infrastructure;

import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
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

/** Persistência de {@code category_rules} por JDBC, na transação de quem chama. O SQL é só de constantes. */
class CategoryRuleStoreJdbc implements CategoryRuleStore {

    private static final String COLUNAS = "id, match_field, match_type, pattern, category_id, priority, source, version";

    private static final String DA_PESSOA = " from category_rules where user_id = ? and deleted_at is null";

    private static final String TODAS = "select " + COLUNAS + DA_PESSOA;

    private static final String BUSCA = TODAS + " and id = ?";

    // o alvo do «on conflict» é só a condição repetida: outra violação continua sendo erro
    private static final String INSERE = "insert into category_rules (id, user_id, category_id, match_field, "
            + "match_type, pattern, priority, source, hit_count, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, 0) "
            + "on conflict (user_id, match_field, match_type, pattern) where deleted_at is null do nothing";

    // num comando só, sem ler antes: duas correções juntas não se cruzam. A regra da pessoa nunca muda
    private static final String APRENDE = "insert into category_rules (id, user_id, category_id, match_field, "
            + "match_type, pattern, priority, source, hit_count, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, 0) "
            + "on conflict (user_id, match_field, match_type, pattern) where deleted_at is null "
            + "do update set category_id = excluded.category_id, updated_at = excluded.updated_at, "
            + "version = category_rules.version + 1 "
            + "where category_rules.source = 'LEARNED' and category_rules.category_id <> excluded.category_id "
            + "returning " + COLUNAS;

    // a única chave única que a edição alcança é a da condição
    private static final String EDITA = "update category_rules set category_id = ?, match_field = ?, match_type = ?, "
            + "pattern = ?, priority = ?, source = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and version = ? and deleted_at is null returning " + COLUNAS;

    private static final String EXCLUI = "update category_rules set deleted_at = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and user_id = ? and deleted_at is null";

    // o desempate é crescente nas duas direções
    private static final String POR_PRIORIDADE = TODAS + " order by priority asc, id asc limit ? offset ?";
    private static final String POR_PRIORIDADE_DESC = TODAS + " order by priority desc, id asc limit ? offset ?";
    private static final String POR_PADRAO = TODAS + " order by pattern asc, id asc limit ? offset ?";
    private static final String POR_PADRAO_DESC = TODAS + " order by pattern desc, id asc limit ? offset ?";

    private static final String TOTAL = "select count(*)" + DA_PESSOA;

    private final JdbcTemplate jdbc;

    CategoryRuleStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<CategoryRule> find(UUID user, UUID id) {
        return jdbc.query(BUSCA, CategoryRuleStoreJdbc::regra, user, id).stream().findFirst();
    }

    @Override
    public List<CategoryRule> all(UUID user) {
        return jdbc.query(TODAS, CategoryRuleStoreJdbc::regra, user);
    }

    @Override
    public void insert(UUID user, CategoryRule rule, Instant when) {
        Timestamp quando = Timestamp.from(when);
        int gravadas = jdbc.update(INSERE, rule.id(), user, rule.categoryId(), rule.matchField().name(),
                rule.matchType().name(), rule.pattern(), rule.priority(), rule.source().name(), quando, quando, user);
        if (gravadas == 0) {
            throw new ConflitoException();
        }
    }

    @Override
    public Optional<CategoryRule> learn(UUID user, CategoryRule rule, Instant when) {
        Timestamp quando = Timestamp.from(when);
        return jdbc.query(APRENDE, CategoryRuleStoreJdbc::regra, rule.id(), user, rule.categoryId(),
                rule.matchField().name(), rule.matchType().name(), rule.pattern(), rule.priority(),
                rule.source().name(), quando, quando, user).stream().findFirst();
    }

    @Override
    public Optional<CategoryRule> update(UUID user, CategoryRule rule, Instant when) {
        try {
            return jdbc.query(EDITA, CategoryRuleStoreJdbc::regra, rule.categoryId(), rule.matchField().name(),
                    rule.matchType().name(), rule.pattern(), rule.priority(), rule.source().name(),
                    Timestamp.from(when), rule.id(), user, rule.version()).stream().findFirst();
        } catch (DuplicateKeyException e) {
            throw new ConflitoException();
        }
    }

    @Override
    public void delete(UUID user, UUID id, Instant when) {
        Timestamp quando = Timestamp.from(when);
        if (jdbc.update(EXCLUI, quando, quando, id, user) == 0) {
            throw new RecursoNaoEncontradoException();
        }
    }

    @Override
    public List<CategoryRule> page(UUID user, PedidoDePagina page) {
        boolean desc = page.direcao() == PedidoDePagina.Direcao.DESC;
        String consulta = "pattern".equals(page.campo())
                ? desc ? POR_PADRAO_DESC : POR_PADRAO
                : desc ? POR_PRIORIDADE_DESC : POR_PRIORIDADE;
        return jdbc.query(consulta, CategoryRuleStoreJdbc::regra, user, page.size(), page.offset());
    }

    @Override
    public long count(UUID user) {
        return Objects.requireNonNull(jdbc.queryForObject(TOTAL, Long.class, user));
    }

    private static CategoryRule regra(ResultSet rs, int linha) throws SQLException {
        return new CategoryRule(rs.getObject("id", UUID.class),
                CategoryRule.MatchField.valueOf(rs.getString("match_field")),
                CategoryRule.MatchType.valueOf(rs.getString("match_type")), rs.getString("pattern"),
                rs.getObject("category_id", UUID.class), rs.getInt("priority"),
                CategoryRule.Source.valueOf(rs.getString("source")), rs.getLong("version"));
    }
}
