package com.fintrack.transactions.infrastructure;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.application.port.out.RecurrenceStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Schedule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** As recorrências por JDBC, na transação de quem chama. O SQL é só de constantes. */
class RecurrenceStoreJdbc implements RecurrenceStore {

    private static final String COLUNAS = "id, account_id, amount, currency, direction, description, merchant_name, "
            + "category_id, rrule, next_occurrence, end_date, created_at, version";

    private static final String INSERE = "insert into recurrences (id, user_id, account_id, amount, currency, "
            + "direction, description, merchant_name, category_id, rrule, next_occurrence, end_date, created_at, "
            + "updated_at, created_by, version) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String VIVAS = " from recurrences where user_id = ? and deleted_at is null";

    private static final String LE = "select " + COLUNAS + VIVAS + " and id = ?";

    private static final String LISTA = "select " + COLUNAS + VIVAS + " order by ";

    // o desempate é crescente nas duas direções
    private static final String FIM = ", id asc limit ? offset ?";

    private static final String CONTA = "select count(*)" + VIVAS;

    private static final String EDITA = "update recurrences set account_id = ?, amount = ?, currency = ?, "
            + "direction = ?, description = ?, merchant_name = ?, category_id = ?, rrule = ?, next_occurrence = ?, "
            + "end_date = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and deleted_at is null and version = ? returning " + COLUNAS;

    private static final String EXCLUI = "update recurrences set deleted_at = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and user_id = ? and deleted_at is null";

    private static final String DEVIDAS = "select id, user_id from recurrences where deleted_at is null "
            + "and next_occurrence <= ? and (end_date is null or next_occurrence <= end_date) ";

    private static final String NA_ORDEM = "order by id limit ?";

    private static final String PRIMEIRAS_DEVIDAS = DEVIDAS + NA_ORDEM;

    private static final String PROXIMAS_DEVIDAS = DEVIDAS + "and id > ? " + NA_ORDEM;

    private static final String AVANCA = "update recurrences set next_occurrence = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and user_id = ? and deleted_at is null and version = ?";

    private static final String HA_NA_CONTA = "select exists (select 1" + VIVAS + " and account_id = ?)";

    private static final String SOLTA_CATEGORIA = "update recurrences set category_id = null, updated_at = ?, "
            + "version = version + 1 where user_id = ? and category_id = ? and deleted_at is null";

    private static final String EXPURGA = "delete from recurrences where user_id = ?";

    private final JdbcTemplate jdbc;

    RecurrenceStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID userId, Recurrence r) {
        Timestamp criada = Timestamp.from(r.createdAt());
        jdbc.update(INSERE, r.id(), userId, r.accountId(), r.amount().amount(), r.amount().currency().code(),
                r.direction().name(), r.description(), r.merchantName(), r.categoryId(), r.schedule().rrule(),
                r.nextDate(), r.endDate(), criada, criada, userId, r.version());
    }

    @Override
    public Optional<Recurrence> find(UUID userId, UUID id) {
        return jdbc.query(LE, RecurrenceStoreJdbc::recorrencia, userId, id).stream().findFirst();
    }

    @Override
    public Pagina<Recurrence> list(UUID userId, PedidoDePagina page) {
        List<Recurrence> achadas = jdbc.query(consulta(page), RecurrenceStoreJdbc::recorrencia, userId, page.size(),
                page.offset());
        long total = Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class, userId));
        return Pagina.de(achadas, page, total);
    }

    @Override
    public Optional<Recurrence> update(UUID userId, Recurrence r, long expectedVersion, Instant now) {
        return jdbc.query(EDITA, RecurrenceStoreJdbc::recorrencia, r.accountId(), r.amount().amount(),
                r.amount().currency().code(), r.direction().name(), r.description(), r.merchantName(),
                r.categoryId(), r.schedule().rrule(), r.nextDate(), r.endDate(), Timestamp.from(now), r.id(), userId,
                expectedVersion).stream().findFirst();
    }

    @Override
    public boolean softDelete(UUID userId, UUID id, Instant now) {
        Timestamp agora = Timestamp.from(now);
        return jdbc.update(EXCLUI, agora, agora, id, userId) == 1;
    }

    @Override
    public List<Due> findDue(LocalDate until, UUID afterId, int limit) {
        if (afterId == null) {
            return jdbc.query(PRIMEIRAS_DEVIDAS, RecurrenceStoreJdbc::devida, until, limit);
        }
        return jdbc.query(PROXIMAS_DEVIDAS, RecurrenceStoreJdbc::devida, until, afterId, limit);
    }

    @Override
    public boolean advance(UUID userId, UUID id, long expectedVersion, LocalDate next, Instant now) {
        return jdbc.update(AVANCA, next, Timestamp.from(now), id, userId, expectedVersion) == 1;
    }

    @Override
    public boolean existsInAccount(UUID userId, UUID accountId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(HA_NA_CONTA, Boolean.class, userId, accountId));
    }

    @Override
    public void uncategorize(UUID userId, UUID categoryId, Instant now) {
        jdbc.update(SOLTA_CATEGORIA, Timestamp.from(now), userId, categoryId);
    }

    @Override
    public void purge(UUID userId) {
        jdbc.update(EXPURGA, userId);
    }

    private static String consulta(PedidoDePagina page) {
        boolean desc = page.direcao() == PedidoDePagina.Direcao.DESC;
        return switch (page.campo()) {
            case "nextDate" -> desc ? LISTA + "next_occurrence desc" + FIM : LISTA + "next_occurrence asc" + FIM;
            case "createdAt" -> desc ? LISTA + "created_at desc" + FIM : LISTA + "created_at asc" + FIM;
            case "description" -> desc ? LISTA + "lower(description) desc" + FIM
                    : LISTA + "lower(description) asc" + FIM;
            default -> throw new IllegalArgumentException("ordem desconhecida");
        };
    }

    private static Recurrence recorrencia(ResultSet rs, int linha) throws SQLException {
        return new Recurrence(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                new Money(rs.getBigDecimal("amount"), new CurrencyCode(rs.getString("currency"))),
                Direction.valueOf(rs.getString("direction")), rs.getString("description"),
                rs.getString("merchant_name"), rs.getObject("category_id", UUID.class),
                Schedule.parse(rs.getString("rrule")), rs.getObject("next_occurrence", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getTimestamp("created_at").toInstant(),
                rs.getLong("version"));
    }

    private static Due devida(ResultSet rs, int linha) throws SQLException {
        return new Due(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class));
    }
}
