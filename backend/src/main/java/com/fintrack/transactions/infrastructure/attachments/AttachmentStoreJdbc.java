package com.fintrack.transactions.infrastructure.attachments;

import com.fintrack.transactions.application.attachments.Attachment;
import com.fintrack.transactions.application.attachments.AttachmentStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code attachments}, sempre pelo {@code user_id}; o expurgo registrado sai de {@code audit_log} e do {@code id} de
 * {@code users}.
 */
class AttachmentStoreJdbc implements AttachmentStore {

    private static final String TRANSACAO =
            "select id from transactions where id = ? and user_id = ? and deleted_at is null";

    private static final String DA_TRANSACAO = " from attachments a join transactions t "
            + "on t.id = a.transaction_id and t.user_id = a.user_id and t.deleted_at is null "
            + "where a.user_id = ? and a.transaction_id = ? and a.deleted_at is null";

    private static final String LE = "select a.id, a.transaction_id, a.file_name, a.content_type, a.size_bytes, "
            + "a.created_at" + DA_TRANSACAO;

    private static final String INSERE = "insert into attachments (id, user_id, transaction_id, storage_key, "
            + "file_name, content_type, size_bytes, sha256, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)";

    private static final String EXCLUI = "update attachments a set deleted_at = ?, updated_at = ?, "
            + "version = a.version + 1 from transactions t where a.id = ? and a.transaction_id = ? and a.user_id = ? "
            + "and a.deleted_at is null and t.id = a.transaction_id and t.user_id = a.user_id and t.deleted_at is null";

    /** Prova positiva: sem a linha na trilha, ninguém conta como expurgado. */
    private static final String EXPURGADOS = "select a.entity_id from audit_log a where a.action = 'ACCOUNT_PURGED' "
            + "and a.entity_type = 'user' and a.entity_id = any(?) "
            + "and not exists (select 1 from users u where u.id = a.entity_id)";

    private final JdbcTemplate jdbc;

    AttachmentStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean lockTransaction(UUID userId, UUID transactionId) {
        return !jdbc.queryForList(TRANSACAO + " for update", UUID.class, transactionId, userId).isEmpty();
    }

    @Override
    public boolean transactionExists(UUID userId, UUID transactionId) {
        return !jdbc.queryForList(TRANSACAO, UUID.class, transactionId, userId).isEmpty();
    }

    @Override
    public int count(UUID userId, UUID transactionId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("select count(*)" + DA_TRANSACAO, Integer.class, userId, transactionId));
    }

    @Override
    public void insert(UUID userId, Attachment anexo, byte[] sha256) {
        Timestamp quando = Timestamp.from(anexo.createdAt());
        jdbc.update(INSERE, anexo.id(), userId, anexo.transactionId(), userId + "/" + anexo.id(), anexo.fileName(),
                anexo.contentType(), anexo.sizeBytes(), sha256, quando, quando, userId);
    }

    @Override
    public List<Attachment> list(UUID userId, UUID transactionId) {
        return jdbc.query(LE + " order by a.created_at, a.id", AttachmentStoreJdbc::ler, userId, transactionId);
    }

    @Override
    public Optional<Attachment> find(UUID userId, UUID transactionId, UUID id) {
        return jdbc.query(LE + " and a.id = ?", AttachmentStoreJdbc::ler, userId, transactionId, id).stream()
                .findFirst();
    }

    @Override
    public boolean softDelete(UUID userId, UUID transactionId, UUID id, Instant when) {
        Timestamp quando = Timestamp.from(when);
        return jdbc.update(EXCLUI, quando, quando, id, transactionId, userId) == 1;
    }

    @Override
    public void purge(UUID userId) {
        jdbc.update("delete from attachments where user_id = ?", userId);
    }

    @Override
    public Set<UUID> purged(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.query(EXPURGADOS,
                consulta -> consulta.setArray(1, consulta.getConnection().createArrayOf("uuid", userIds.toArray())),
                (linha, numero) -> linha.getObject("entity_id", UUID.class)));
    }

    private static Attachment ler(ResultSet linha, int numero) throws SQLException {
        return new Attachment(linha.getObject("id", UUID.class), linha.getObject("transaction_id", UUID.class),
                linha.getString("file_name"), linha.getString("content_type"), linha.getLong("size_bytes"),
                linha.getTimestamp("created_at").toInstant());
    }
}
