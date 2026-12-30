package com.fintrack.transactions.infrastructure;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** As transações por JDBC, na transação de quem chama. O SQL é só de constantes. */
class TransactionStoreJdbc implements TransactionStore {

    private static final String COLUNAS = "id, account_id, amount, currency, direction, status, booked_at, "
            + "description, merchant_name, category_id, category_source, origin, notes, international, created_at, "
            + "version";

    private static final String INSERE = "insert into transactions (id, user_id, account_id, amount, currency, "
            + "direction, status, booked_at, description, merchant_name, category_id, category_source, origin, notes, "
            + "international, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String LE = "select " + COLUNAS
            + " from transactions where id = ? and user_id = ? and deleted_at is null";

    private static final String EDITA = "update transactions set account_id = ?, amount = ?, currency = ?, "
            + "direction = ?, booked_at = ?, description = ?, merchant_name = ?, category_id = ?, "
            + "category_source = ?, notes = ?, international = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and deleted_at is null and version = ? returning " + COLUNAS;

    private static final String EXCLUI = "update transactions set deleted_at = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and user_id = ? and deleted_at is null returning " + COLUNAS;

    private static final String HA_NA_CONTA = "select exists (select 1 from transactions "
            + "where account_id = ? and user_id = ? and deleted_at is null)";

    private static final String SOLTA_CATEGORIA = "update transactions set category_id = null, "
            + "category_source = 'NONE', updated_at = ?, version = version + 1 "
            + "where user_id = ? and category_id = ? and deleted_at is null";

    private static final String EXPURGA = "delete from transactions where user_id = ?";

    private final JdbcTemplate jdbc;

    TransactionStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID userId, Transaction t) {
        Timestamp criada = Timestamp.from(t.createdAt());
        jdbc.update(INSERE, t.id(), userId, t.accountId(), t.amount().amount(), t.amount().currency().code(),
                t.direction().name(), t.status().name(), emUtc(t.bookedAt()), t.description(), t.merchantName(),
                t.categoryId(), t.categorySource().name(), t.origin().name(), t.notes(), t.international(), criada,
                criada, userId, t.version());
    }

    @Override
    public Optional<Transaction> find(UUID userId, UUID id) {
        return jdbc.query(LE, TransactionStoreJdbc::transacao, id, userId).stream().findFirst();
    }

    @Override
    public Optional<Transaction> update(UUID userId, Transaction t, long expectedVersion, Instant now) {
        return jdbc.query(EDITA, TransactionStoreJdbc::transacao, t.accountId(), t.amount().amount(),
                t.amount().currency().code(), t.direction().name(), emUtc(t.bookedAt()), t.description(),
                t.merchantName(), t.categoryId(), t.categorySource().name(), t.notes(), t.international(),
                Timestamp.from(now), t.id(), userId, expectedVersion).stream().findFirst();
    }

    @Override
    public Optional<Transaction> softDelete(UUID userId, UUID id, Instant now) {
        Timestamp agora = Timestamp.from(now);
        return jdbc.query(EXCLUI, TransactionStoreJdbc::transacao, agora, agora, id, userId).stream().findFirst();
    }

    @Override
    public boolean existsInAccount(UUID userId, UUID accountId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(HA_NA_CONTA, Boolean.class, accountId, userId));
    }

    @Override
    public void uncategorize(UUID userId, UUID categoryId, Instant now) {
        jdbc.update(SOLTA_CATEGORIA, Timestamp.from(now), userId, categoryId);
    }

    @Override
    public void purge(UUID userId) {
        jdbc.update(EXPURGA, userId);
    }

    // OffsetDateTime, e não Timestamp: a data do lançamento pode ser antiga, e o fuso da JVM não entra na conta
    private static OffsetDateTime emUtc(Instant instante) {
        return instante.atOffset(ZoneOffset.UTC);
    }

    private static Transaction transacao(ResultSet rs, int linha) throws SQLException {
        return new Transaction(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                new Money(rs.getBigDecimal("amount"), new CurrencyCode(rs.getString("currency"))),
                Direction.valueOf(rs.getString("direction")), Transaction.Status.valueOf(rs.getString("status")),
                rs.getObject("booked_at", OffsetDateTime.class).toInstant(), rs.getString("description"),
                rs.getString("merchant_name"), rs.getObject("category_id", UUID.class),
                Transaction.CategorySource.valueOf(rs.getString("category_source")),
                Transaction.Origin.valueOf(rs.getString("origin")), rs.getString("notes"),
                rs.getBoolean("international"), rs.getTimestamp("created_at").toInstant(), rs.getLong("version"));
    }
}
