package com.fintrack.shared.outbox;

import com.fintrack.shared.web.CorrelationIdFilter;
import com.github.f4b6a3.uuid.UuidCreator;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** A tabela {@code outbox_events}. */
class OutboxJdbc implements Outbox, OutboxStore {

    private static final String INSERT = "insert into outbox_events (id, aggregate_type, aggregate_id, event_type, "
            + "payload, occurred_at) values (?, ?, ?, ?, ?::jsonb, ?)";
    private static final String COLUNAS = "select id, aggregate_type, aggregate_id, event_type, "
            + "payload::text as payload, occurred_at from outbox_events where published_at is null ";
    private static final String TRAVA = "order by occurred_at, id limit ? for update skip locked";
    private static final String DO_COMECO = COLUNAS + TRAVA;
    private static final String DEPOIS_DE = COLUNAS + "and (occurred_at, id) > (?, ?) " + TRAVA;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final JsonMapper json;

    OutboxJdbc(JdbcTemplate jdbc, Clock clock, JsonMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(OutboxEvent event) {
        Instant agora = clock.instant();
        UUID id = UuidCreator.getTimeOrderedEpoch(agora);
        String correlacao = MDC.get(CorrelationIdFilter.CHAVE);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", 1);
        payload.put("correlationId", correlacao == null ? id.toString() : correlacao);
        payload.put("data", event.data());
        jdbc.update(INSERT, id, event.aggregateType(), event.aggregateId(), event.eventType(),
                json.writeValueAsString(payload), Timestamp.from(agora));
        return id;
    }

    @Override
    public List<OutboxMessage> lockPending(OutboxMessage after, int limit) {
        if (after == null) {
            return jdbc.query(DO_COMECO, OutboxJdbc::linha, limit);
        }
        return jdbc.query(DEPOIS_DE, OutboxJdbc::linha, Timestamp.from(after.occurredAt()), after.id(), limit);
    }

    /**
     * Com ponto de salvamento por SQL: o gerenciador de transação é o do JPA, que recusa {@code PROPAGATION_NESTED}.
     * Sem ele, o primeiro erro abortaria a transação e levaria junto as marcas do lote.
     */
    @Override
    public void markPublished(UUID id, Instant at) {
        jdbc.execute("savepoint marca_do_outbox");
        boolean marcada = false;
        try {
            jdbc.update("update outbox_events set published_at = ? where id = ?", Timestamp.from(at), id);
            marcada = true;
        } finally {
            if (!marcada) {
                jdbc.execute("rollback to savepoint marca_do_outbox");
            }
            jdbc.execute("release savepoint marca_do_outbox");
        }
    }

    @Override
    public int deletePublishedBefore(Instant cutoff) {
        return jdbc.update("delete from outbox_events where published_at < ?", Timestamp.from(cutoff));
    }

    /** Quantas linhas esperam publicação. */
    long pendentes() {
        return Objects.requireNonNull(
                jdbc.queryForObject("select count(*) from outbox_events where published_at is null", Long.class));
    }

    /** Há quanto tempo a pendente mais antiga espera; zero sem pendentes. */
    Duration idadeDoMaisAntigo() {
        Timestamp maisAntiga = jdbc.queryForObject(
                "select min(occurred_at) from outbox_events where published_at is null", Timestamp.class);
        return maisAntiga == null ? Duration.ZERO : Duration.between(maisAntiga.toInstant(), clock.instant());
    }

    private static OutboxMessage linha(ResultSet rs, int numero) throws SQLException {
        return new OutboxMessage(rs.getObject("id", UUID.class), rs.getString("aggregate_type"),
                rs.getObject("aggregate_id", UUID.class), rs.getString("event_type"), rs.getString("payload"),
                rs.getTimestamp("occurred_at").toInstant());
    }
}
