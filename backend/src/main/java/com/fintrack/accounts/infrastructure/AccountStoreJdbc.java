package com.fintrack.accounts.infrastructure;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** As contas por JDBC. O SQL é só de constantes: o que vem de fora entra por parâmetro. */
class AccountStoreJdbc implements AccountStore {

    private static final String COLUNAS = "id, type, name, institution_id, number_masked, opening_balance, balance, "
            + "balance_currency, credit_limit, closing_day, due_day, created_at, version";

    private static final String INSERE = "insert into accounts (id, user_id, institution_id, type, name, "
            + "number_masked, opening_balance, balance, balance_currency, balance_updated_at, credit_limit, "
            + "closing_day, due_day, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String LE = "select " + COLUNAS
            + " from accounts where id = ? and user_id = ? and deleted_at is null";

    private static final String FILTRO = " from accounts where user_id = ? and deleted_at is null "
            + "and (cast(? as text) is null or type = cast(? as text))";

    private static final String LISTA = "select " + COLUNAS + FILTRO + " order by ";

    // o desempate é crescente nas duas direções
    private static final String FIM = ", id asc limit ? offset ?";

    private static final String CONTA = "select count(*)" + FILTRO;

    // um comando só: o saldo se desloca sobre a linha que o UPDATE trava, sem perder um movimento em curso
    private static final String EDITA = "update accounts set "
            + "name = coalesce(cast(? as text), name), "
            + "institution_id = case when ? then null else coalesce(cast(? as uuid), institution_id) end, "
            + "number_masked = case when ? then null else coalesce(cast(? as text), number_masked) end, "
            + "credit_limit = case when ? then null else coalesce(cast(? as numeric), credit_limit) end, "
            + "closing_day = case when ? then null else coalesce(cast(? as smallint), closing_day) end, "
            + "due_day = case when ? then null else coalesce(cast(? as smallint), due_day) end, "
            + "balance = balance + (coalesce(cast(? as numeric), opening_balance) - opening_balance), "
            + "balance_updated_at = case when cast(? as numeric) <> opening_balance then ? "
            + "else balance_updated_at end, "
            + "opening_balance = coalesce(cast(? as numeric), opening_balance), "
            + "updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and deleted_at is null and version = ? returning " + COLUNAS;

    // relativo e na linha que o próprio UPDATE trava: ler, somar em Java e gravar perderia movimento
    private static final String MOVE = "update accounts set balance = balance + ?, balance_updated_at = ?, "
            + "updated_at = ? where id = ? and user_id = ? and deleted_at is null";

    /** {@code numeric_value_out_of_range}: o saldo não cabe no {@code NUMERIC(19,4)}. */
    private static final String FORA_DA_FAIXA = "22003";

    private static final String EXCLUI = "update accounts set deleted_at = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and deleted_at is null";

    private static final String EXPURGA = "delete from accounts where user_id = ?";

    private final JdbcTemplate jdbc;

    AccountStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID userId, AccountView conta) {
        Timestamp criada = Timestamp.from(conta.createdAt());
        jdbc.update(INSERE, conta.id(), userId, conta.institutionId(), conta.type().name(), conta.name(),
                conta.numberLast4(), conta.openingBalance().amount(), conta.balance().amount(),
                conta.openingBalance().currency().code(), criada, valor(conta.creditLimit()), conta.closingDay(),
                conta.dueDay(), criada, criada, userId, conta.version());
    }

    @Override
    public Optional<AccountView> find(UUID userId, UUID id) {
        return jdbc.query(LE, AccountStoreJdbc::conta, id, userId).stream().findFirst();
    }

    @Override
    public Pagina<AccountView> list(UUID userId, AccountType type, PedidoDePagina page) {
        String tipo = type == null ? null : type.name();
        List<AccountView> contas = jdbc.query(consulta(page), AccountStoreJdbc::conta, userId, tipo, tipo,
                page.size(), page.offset());
        long total = Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class, userId, tipo, tipo));
        return Pagina.de(contas, page, total);
    }

    @Override
    public Optional<AccountView> update(UpdateAccountCommand c, Instant now) {
        Timestamp agora = Timestamp.from(now);
        BigDecimal abertura = valor(c.openingBalance());
        try {
            return jdbc.query(EDITA, AccountStoreJdbc::conta, c.name(),
                    c.cleared().contains("institutionId"), c.institutionId(),
                    c.cleared().contains("numberLast4"), c.numberLast4(),
                    c.cleared().contains("creditLimit"), valor(c.creditLimit()),
                    c.cleared().contains("closingDay"), c.closingDay(),
                    c.cleared().contains("dueDay"), c.dueDay(),
                    abertura, abertura, agora, abertura, agora,
                    c.id(), c.userId(), c.expectedVersion())
                    .stream().findFirst();
        } catch (DataAccessException e) {
            throw conflitoSeEstourou(e);
        }
    }

    @Override
    public boolean move(UUID userId, UUID id, Money delta, Instant now) {
        Timestamp agora = Timestamp.from(now);
        try {
            return jdbc.update(MOVE, delta.amount(), agora, agora, id, userId) == 1;
        } catch (DataAccessException e) {
            throw conflitoSeEstourou(e);
        }
    }

    @Override
    public boolean softDelete(UUID userId, UUID id, Instant now) {
        Timestamp agora = Timestamp.from(now);
        return jdbc.update(EXCLUI, agora, agora, id, userId) == 1;
    }

    @Override
    public void purge(UUID userId) {
        jdbc.update(EXPURGA, userId);
    }

    /** Só o estouro vira conflito; qualquer outra falha do banco segue como veio. */
    private static RuntimeException conflitoSeEstourou(DataAccessException e) {
        return e.getMostSpecificCause() instanceof SQLException sql && FORA_DA_FAIXA.equals(sql.getSQLState())
                ? new ConflitoException() : e;
    }

    private static String consulta(PedidoDePagina page) {
        boolean desc = page.direcao() == PedidoDePagina.Direcao.DESC;
        return switch (page.campo()) {
            case "name" -> desc ? LISTA + "lower(name) desc" + FIM : LISTA + "lower(name) asc" + FIM;
            case "createdAt" -> desc ? LISTA + "created_at desc" + FIM : LISTA + "created_at asc" + FIM;
            default -> throw new IllegalArgumentException("ordem desconhecida");
        };
    }

    private static BigDecimal valor(Money dinheiro) {
        return dinheiro == null ? null : dinheiro.amount();
    }

    private static AccountView conta(ResultSet rs, int linha) throws SQLException {
        CurrencyCode moeda = new CurrencyCode(rs.getString("balance_currency"));
        BigDecimal limite = rs.getBigDecimal("credit_limit");
        return new AccountView(rs.getObject("id", UUID.class), AccountType.valueOf(rs.getString("type")),
                rs.getString("name"), rs.getObject("institution_id", UUID.class), rs.getString("number_masked"),
                new Money(rs.getBigDecimal("opening_balance"), moeda), new Money(rs.getBigDecimal("balance"), moeda),
                limite == null ? null : new Money(limite, moeda), inteiro(rs, "closing_day"), inteiro(rs, "due_day"),
                rs.getTimestamp("created_at").toInstant(), rs.getLong("version"));
    }

    private static Integer inteiro(ResultSet rs, String coluna) throws SQLException {
        int valor = rs.getInt(coluna);
        return rs.wasNull() ? null : valor;
    }
}
