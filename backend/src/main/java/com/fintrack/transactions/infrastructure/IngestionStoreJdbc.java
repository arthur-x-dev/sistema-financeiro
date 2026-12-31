package com.fintrack.transactions.infrastructure;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.IngestionStore;
import com.fintrack.transactions.domain.Direction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** As transações importadas por JDBC, na transação de quem chama. O SQL é só de constantes. */
class IngestionStoreJdbc implements IngestionStore {

    private static final String COLUNAS = TransactionStoreJdbc.COLUNAS
            + ", bank_connection_id, external_id, deleted_at, withdrawn_at";

    // «no key»: quem insere comprovante ou tag na linha trava só a chave, e não espera nem é esperado
    private static final String TRAVA = "order by id for no key update";

    private static final String TRAVA_DA_CONEXAO = "select " + COLUNAS + " from transactions "
            + "where user_id = ? and bank_connection_id = ? and external_id = any(cast(? as text[])) " + TRAVA;

    private static final String TRAVA_DO_ARQUIVO = "select " + COLUNAS + " from transactions "
            + "where user_id = ? and bank_connection_id is null and (account_id, external_id) in "
            + "(select k.conta, k.externo from unnest(cast(? as uuid[]), cast(? as text[])) as k(conta, externo)) "
            + TRAVA;

    private static final String INSERE = "insert into transactions (id, user_id, account_id, amount, currency, "
            + "direction, status, booked_at, description, merchant_name, category_id, category_source, origin, "
            + "international, created_at, updated_at, created_by, version, bank_connection_id, external_id, "
            + "duplicate_of_id) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ";

    // o alvo do conflito repete o predicado do índice parcial
    private static final String INSERE_DA_CONEXAO = INSERE
            + "on conflict (bank_connection_id, external_id) where bank_connection_id is not null do nothing";

    private static final String INSERE_DO_ARQUIVO = INSERE
            + "on conflict (account_id, external_id) where bank_connection_id is null do nothing";

    private static final String PARECIDAS = "select " + COLUNAS + ", duplicate_of_id is not null or exists "
            + "(select 1 from transactions d where d.duplicate_of_id = transactions.id and d.deleted_at is null) "
            + "as suspected from transactions where user_id = ? and account_id = ? and booked_at >= ? "
            + "and booked_at < ? and amount = ? and direction = ? order by id";

    // a que volta perde o apontamento se, enquanto fora, outra viva passou a apontar para a mesma linha
    private static final String MUDA = "update transactions set amount = ?, direction = ?, status = ?, booked_at = ?, "
            + "description = ?, merchant_name = ?, category_id = ?, category_source = ?, bank_connection_id = ?, "
            + "external_id = ?, duplicate_of_id = case when deleted_at is not null and not ? and exists (select 1 "
            + "from transactions d where d.duplicate_of_id = transactions.duplicate_of_id and d.id <> transactions.id "
            + "and d.deleted_at is null) then null else duplicate_of_id end, "
            + "deleted_at = case when ? then coalesce(deleted_at, ?) end, "
            + "withdrawn_at = case when ? then coalesce(withdrawn_at, ?) end, updated_at = ?, version = version + 1 "
            + "where id = ? and user_id = ? and version = ?";

    private static final String RETIRA = "with alvos as (select id from transactions where user_id = ? "
            + "and bank_connection_id = ? and status = 'PENDING' and deleted_at is null and booked_at >= ? "
            + "and external_id <> all(cast(? as text[])) " + TRAVA + ") "
            + "update transactions t set deleted_at = ?, withdrawn_at = ?, updated_at = ?, version = t.version + 1 "
            + "from alvos where t.id = alvos.id returning t.id";

    private final JdbcTemplate jdbc;

    IngestionStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Stored> lock(UUID userId, UUID connectionId, List<Key> keys) {
        String[] externos = keys.stream().map(Key::externalId).toArray(String[]::new);
        if (connectionId != null) {
            return jdbc.query(TRAVA_DA_CONEXAO, IngestionStoreJdbc::linha, userId, connectionId, externos);
        }
        String[] contas = keys.stream().map(k -> k.accountId().toString()).toArray(String[]::new);
        return jdbc.query(TRAVA_DO_ARQUIVO, IngestionStoreJdbc::linha, userId, contas, externos);
    }

    @Override
    public boolean insert(UUID userId, Stored added, UUID duplicateOfId) {
        Transaction t = added.transaction();
        Timestamp criada = Timestamp.from(t.createdAt());
        return jdbc.update(added.connectionId() == null ? INSERE_DO_ARQUIVO : INSERE_DA_CONEXAO, t.id(), userId,
                t.accountId(), t.amount().amount(), t.amount().currency().code(), t.direction().name(),
                t.status().name(), emUtc(t.bookedAt()), t.description(), t.merchantName(), t.categoryId(),
                t.categorySource().name(), t.origin().name(), t.international(), criada, criada, userId, t.version(),
                added.connectionId(), added.externalId(), duplicateOfId) == 1;
    }

    @Override
    public List<Candidate> candidates(UUID userId, UUID accountId, Instant from, Instant until, Money amount,
            Direction direction) {
        return jdbc.query(PARECIDAS, (rs, n) -> new Candidate(linha(rs, n), rs.getBoolean("suspected")), userId,
                accountId, emUtc(from), emUtc(until), amount.amount(), direction.name());
    }

    @Override
    public boolean update(UUID userId, Stored changed, long expectedVersion, Instant now) {
        Transaction t = changed.transaction();
        Timestamp agora = Timestamp.from(now);
        return jdbc.update(MUDA, t.amount().amount(), t.direction().name(), t.status().name(), emUtc(t.bookedAt()),
                t.description(), t.merchantName(), t.categoryId(), t.categorySource().name(), changed.connectionId(),
                changed.externalId(), changed.deleted(), changed.deleted(), agora, changed.withdrawn(), agora, agora,
                t.id(), userId, expectedVersion) == 1;
    }

    @Override
    public List<UUID> withdraw(UUID userId, UUID connectionId, Instant since, Set<String> seen, Instant now) {
        // o id com U+0000 nunca foi gravado, e o banco recusaria o comando
        String[] vistos = seen.stream().filter(id -> id.indexOf('\0') < 0).toArray(String[]::new);
        Timestamp agora = Timestamp.from(now);
        return jdbc.queryForList(RETIRA, UUID.class, userId, connectionId, emUtc(since), vistos, agora, agora, agora);
    }

    private static Stored linha(ResultSet rs, int numero) throws SQLException {
        return new Stored(TransactionStoreJdbc.transacao(rs, numero),
                rs.getObject("bank_connection_id", UUID.class), rs.getString("external_id"),
                rs.getObject("deleted_at") != null, rs.getObject("withdrawn_at") != null);
    }

    private static OffsetDateTime emUtc(Instant instante) {
        return instante.atOffset(ZoneOffset.UTC);
    }
}
