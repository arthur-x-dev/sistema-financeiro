package com.fintrack.integrations.infrastructure.webhook;

import com.fintrack.integrations.application.port.out.WebhookStore;
import com.fintrack.integrations.domain.WebhookStatus;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Os avisos por JDBC, na transação de quem chama. O SQL é só de constantes. */
class WebhookStoreJdbc implements WebhookStore {

    private static final String INSERE = "insert into webhook_events (id, provider, external_event_id, signed_at, "
            + "received_at, payload, status) values (?, ?, ?, ?, ?, ?::jsonb, 'RECEIVED') "
            + "on conflict (provider, external_event_id) do nothing";

    private static final String TENTA = "update webhook_events set attempts = attempts + 1, "
            + "status = case when status = 'RECEIVED' then 'PUBLISHED' else status end where id = ? "
            + "returning provider, payload->>'type' as type, payload->>'connectionId' as ref, status, attempts";

    private static final String LIGA = "update webhook_events set bank_connection_id = ?, user_id = ? where id = ?";

    private static final String ENCERRA = "update webhook_events set status = ?, last_error = ? where id = ?";

    private static final String EXPURGA = "delete from webhook_events where received_at < ?";

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    WebhookStoreJdbc(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public boolean insert(UUID id, String provider, VerifiedWebhook event, Instant receivedAt) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("eventId", event.eventId());
        payload.put("type", event.type().name());
        payload.put("connectionId", event.providerRef());
        payload.put("occurredAt", event.occurredAt().toString());
        try {
            return jdbc.update(INSERE, id, provider, event.eventId(), Timestamp.from(event.signedAt()),
                    Timestamp.from(receivedAt), json.writeValueAsString(payload)) == 1;
        } catch (DataIntegrityViolationException e) {
            // sem a causa: o texto do banco repete a linha, com os ids do provedor
            throw new IllegalStateException("violacao ao gravar o aviso " + id);
        }
    }

    @Override
    public Optional<Pending> startAttempt(UUID id) {
        return jdbc.query(TENTA, (rs, linha) -> new Pending(rs.getString("provider"),
                VerifiedWebhook.Type.valueOf(rs.getString("type")), rs.getString("ref"),
                WebhookStatus.valueOf(rs.getString("status")), rs.getInt("attempts")), id).stream().findFirst();
    }

    @Override
    public void link(UUID id, UUID connectionId, UUID userId) {
        jdbc.update(LIGA, connectionId, userId, id);
    }

    @Override
    public void finish(UUID id, WebhookStatus status, String error) {
        jdbc.update(ENCERRA, status.name(), error, id);
    }

    @Override
    public int deleteReceivedBefore(Instant cutoff) {
        return jdbc.update(EXPURGA, Timestamp.from(cutoff));
    }
}
