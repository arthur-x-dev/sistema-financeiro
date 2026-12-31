package com.fintrack.transactions.infrastructure;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import com.github.f4b6a3.uuid.UuidCreator;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** As transações por JDBC, na transação de quem chama. O SQL é só de constantes. */
class TransactionStoreJdbc implements TransactionStore {

    static final String COLUNAS = "id, account_id, amount, currency, direction, status, booked_at, "
            + "description, merchant_name, category_id, category_source, origin, notes, international, created_at, "
            + "version, transfer_group_id, installment_group_id, installment_number, installment_total, "
            + "recurrence_id, occurrence_date, "
            // subconsulta, e não join: nenhuma linha da transação se repete
            + "array(select t.name from transaction_tags tt join tags t on t.id = tt.tag_id and t.user_id = tt.user_id "
            + "where tt.transaction_id = transactions.id and tt.user_id = transactions.user_id "
            + "order by lower(t.name)) as tags";

    private static final String INSERE = "insert into transactions (id, user_id, account_id, amount, currency, "
            + "direction, status, booked_at, description, merchant_name, category_id, category_source, origin, notes, "
            + "international, created_at, updated_at, created_by, version, transfer_group_id, installment_group_id, "
            + "installment_number, installment_total, recurrence_id, occurrence_date) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String LE = "select " + COLUNAS
            + " from transactions where id = ? and user_id = ? and deleted_at is null";

    private static final String PERNAS = "select " + COLUNAS
            + " from transactions where transfer_group_id = ? and user_id = ? and deleted_at is null";

    private static final String EDITA = "update transactions set account_id = ?, amount = ?, currency = ?, "
            + "direction = ?, status = ?, booked_at = ?, description = ?, merchant_name = ?, category_id = ?, "
            + "category_source = ?, notes = ?, international = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and deleted_at is null and version = ? returning " + COLUNAS;

    private static final String EXCLUI = "update transactions set deleted_at = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and user_id = ? and deleted_at is null returning " + COLUNAS;

    // a que veio do banco quem efetiva é o banco, e não a data
    private static final String PENDENTES = "select id, user_id, booked_at from transactions "
            + "where status = 'PENDING' and deleted_at is null and bank_connection_id is null and booked_at < ? ";

    private static final String NA_ORDEM = "order by booked_at, id limit ?";

    private static final String PRIMEIRAS_PENDENTES = PENDENTES + NA_ORDEM;

    private static final String PROXIMAS_PENDENTES = PENDENTES + "and (booked_at, id) > (?, ?) " + NA_ORDEM;

    // condicional: quem mudou, apagou ou já efetivou a linha depois da lista não deixa nada a gravar
    private static final String EFETIVA = "update transactions set status = 'POSTED', updated_at = ?, "
            + "version = version + 1 where id = ? and user_id = ? and status = 'PENDING' and deleted_at is null "
            + "and bank_connection_id is null and booked_at < ? returning " + COLUNAS;

    private static final String HA_NA_CONTA = "select exists (select 1 from transactions "
            + "where account_id = ? and user_id = ? and deleted_at is null)";

    // também a retirada pelo banco, que pode voltar às listas
    private static final String SOLTA_CATEGORIA = "update transactions set category_id = null, "
            + "category_source = 'NONE', updated_at = ?, version = version + 1 "
            + "where user_id = ? and category_id = ? and (deleted_at is null or withdrawn_at is not null)";

    private static final String DESMARCA = "delete from transaction_tags where transaction_id = ? and user_id = ?";

    // na ordem de lower(name), igual em todo pedido, para dois pedidos não se esperarem em cruz; entre iguais, a
    // primeira da lista dá a grafia. Quem perde a corrida de um nome espera o vencedor e não insere
    private static final String CRIA_TAGS = "insert into tags (id, user_id, name, created_at, updated_at, "
            + "created_by, version) select cast(n.id as uuid), ?, n.name, ?, ?, ?, 0 "
            + "from unnest(cast(? as text[]), cast(? as text[])) with ordinality as n(id, name, posicao) "
            + "order by lower(n.name), n.posicao "
            + "on conflict (user_id, lower(name)) where deleted_at is null do nothing";

    // outro comando: em READ COMMITTED, o que inseriu não veria a linha do vencedor
    private static final String MARCA = "with marcadas as (insert into transaction_tags (transaction_id, tag_id, "
            + "user_id) select ?, id, user_id from tags where user_id = ? and deleted_at is null "
            + "and lower(name) in (select lower(n.name) from unnest(cast(? as text[])) as n(name)) returning tag_id) "
            + "select t.name from tags t join marcadas m on m.tag_id = t.id order by lower(t.name)";

    private static final String EXPURGA_VINCULOS = "delete from transaction_tags where user_id = ?";

    private static final String EXPURGA_TAGS = "delete from tags where user_id = ?";

    private static final String EXPURGA = "delete from transactions where user_id = ?";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    TransactionStoreJdbc(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void insert(UUID userId, Transaction t) {
        Timestamp criada = Timestamp.from(t.createdAt());
        Transaction.Installment parcela = t.installment();
        Transaction.Occurrence ocorrencia = t.occurrence();
        jdbc.update(INSERE, t.id(), userId, t.accountId(), t.amount().amount(), t.amount().currency().code(),
                t.direction().name(), t.status().name(), emUtc(t.bookedAt()), t.description(), t.merchantName(),
                t.categoryId(), t.categorySource().name(), t.origin().name(), t.notes(), t.international(), criada,
                criada, userId, t.version(), t.transferGroupId(), parcela == null ? null : parcela.groupId(),
                parcela == null ? null : parcela.number(), parcela == null ? null : parcela.total(),
                ocorrencia == null ? null : ocorrencia.recurrenceId(),
                ocorrencia == null ? null : ocorrencia.date());
    }

    @Override
    public Optional<Transaction> find(UUID userId, UUID id) {
        return jdbc.query(LE, TransactionStoreJdbc::transacao, id, userId).stream().findFirst();
    }

    @Override
    public Optional<Transaction> update(UUID userId, Transaction t, long expectedVersion, Instant now) {
        return jdbc.query(EDITA, TransactionStoreJdbc::transacao, t.accountId(), t.amount().amount(),
                t.amount().currency().code(), t.direction().name(), t.status().name(), emUtc(t.bookedAt()),
                t.description(),
                t.merchantName(), t.categoryId(), t.categorySource().name(), t.notes(), t.international(),
                Timestamp.from(now), t.id(), userId, expectedVersion).stream().findFirst();
    }

    @Override
    public List<String> replaceTags(UUID userId, UUID transactionId, List<String> tags) {
        jdbc.update(DESMARCA, transactionId, userId);
        if (tags.isEmpty()) {
            return List.of();
        }
        Instant agora = clock.instant();
        String[] nomes = tags.toArray(String[]::new);
        String[] ids = tags.stream().map(tag -> UuidCreator.getTimeOrderedEpoch(agora).toString())
                .toArray(String[]::new);
        jdbc.update(CRIA_TAGS, userId, emUtc(agora), emUtc(agora), userId, ids, nomes);
        return jdbc.queryForList(MARCA, String.class, transactionId, userId, nomes);
    }

    @Override
    public Optional<Transaction> softDelete(UUID userId, UUID id, Instant now) {
        Timestamp agora = Timestamp.from(now);
        return jdbc.query(EXCLUI, TransactionStoreJdbc::transacao, agora, agora, id, userId).stream().findFirst();
    }

    @Override
    public List<Pending> findPending(Instant before, Pending after, int limit) {
        if (after == null) {
            return jdbc.query(PRIMEIRAS_PENDENTES, TransactionStoreJdbc::pendente, emUtc(before), limit);
        }
        return jdbc.query(PROXIMAS_PENDENTES, TransactionStoreJdbc::pendente, emUtc(before), emUtc(after.bookedAt()),
                after.id(), limit);
    }

    @Override
    public Optional<Transaction> post(UUID userId, UUID id, Instant before, Instant now) {
        return jdbc.query(EFETIVA, TransactionStoreJdbc::transacao, Timestamp.from(now), id, userId, emUtc(before))
                .stream().findFirst();
    }

    @Override
    public List<Transaction> findTransfer(UUID userId, UUID transferGroupId) {
        return jdbc.query(PERNAS, TransactionStoreJdbc::transacao, transferGroupId, userId);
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
        jdbc.update(EXPURGA_VINCULOS, userId);
        jdbc.update(EXPURGA_TAGS, userId);
        jdbc.update(EXPURGA, userId);
    }

    // OffsetDateTime, e não Timestamp: a data do lançamento pode ser antiga, e o fuso da JVM não entra na conta
    private static OffsetDateTime emUtc(Instant instante) {
        return instante.atOffset(ZoneOffset.UTC);
    }

    static Transaction transacao(ResultSet rs, int linha) throws SQLException {
        return new Transaction(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class),
                new Money(rs.getBigDecimal("amount"), new CurrencyCode(rs.getString("currency"))),
                Direction.valueOf(rs.getString("direction")), Transaction.Status.valueOf(rs.getString("status")),
                rs.getObject("booked_at", OffsetDateTime.class).toInstant(), rs.getString("description"),
                rs.getString("merchant_name"), rs.getObject("category_id", UUID.class),
                Transaction.CategorySource.valueOf(rs.getString("category_source")),
                Transaction.Origin.valueOf(rs.getString("origin")), rs.getString("notes"),
                rs.getBoolean("international"), rs.getTimestamp("created_at").toInstant(), rs.getLong("version"),
                textos(rs.getArray("tags")), rs.getObject("transfer_group_id", UUID.class), parcela(rs), ocorrencia(rs));
    }

    private static Transaction.Installment parcela(ResultSet rs) throws SQLException {
        UUID grupo = rs.getObject("installment_group_id", UUID.class);
        return grupo == null ? null : new Transaction.Installment(grupo, rs.getInt("installment_number"),
                rs.getInt("installment_total"));
    }

    private static Transaction.Occurrence ocorrencia(ResultSet rs) throws SQLException {
        UUID recorrencia = rs.getObject("recurrence_id", UUID.class);
        return recorrencia == null ? null
                : new Transaction.Occurrence(recorrencia, rs.getObject("occurrence_date", LocalDate.class));
    }

    private static Pending pendente(ResultSet rs, int linha) throws SQLException {
        return new Pending(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getObject("booked_at", OffsetDateTime.class).toInstant());
    }

    private static List<String> textos(Array array) throws SQLException {
        try {
            return List.of((String[]) array.getArray());
        } finally {
            array.free();
        }
    }
}
