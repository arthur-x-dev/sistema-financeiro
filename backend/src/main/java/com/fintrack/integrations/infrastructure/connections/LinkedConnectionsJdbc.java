package com.fintrack.integrations.infrastructure.connections;

import com.fintrack.integrations.application.port.out.LinkedConnections;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** As conexões pela referência do provedor, por JDBC. O SQL é só de constantes. */
class LinkedConnectionsJdbc implements LinkedConnections {

    private static final String PELA_REFERENCIA = "select id, user_id, status, credentials_enc, credentials_key_id "
            + "from bank_connections where provider = ? and provider_connection_ref = ? and deleted_at is null";

    /** À direita do {@code set}, {@code status} é o de antes: é o que separa a transição da renovação do prazo. */
    private static final String APLICA = "update bank_connections set status = ?, "
            + "status_reason = case when status = ? then status_reason else ? end, "
            + "consent_expires_at = coalesce(cast(? as timestamptz), consent_expires_at), "
            + "credentials_enc = case when ? = 'REVOKED' then null else credentials_enc end, "
            + "credentials_key_id = case when ? = 'REVOKED' then null else credentials_key_id end, "
            + "updated_at = ?, version = version + 1 where id = ? and status = ? and deleted_at is null "
            + "and (status <> ? or consent_expires_at is distinct from "
            + "coalesce(cast(? as timestamptz), consent_expires_at))";

    private final JdbcTemplate jdbc;

    LinkedConnectionsJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Linked> findByRef(String provider, String providerRef) {
        return jdbc.query(PELA_REFERENCIA, LinkedConnectionsJdbc::conexao, provider, providerRef).stream()
                .findFirst();
    }

    @Override
    public boolean update(UUID id, ConnectionStatus from, ConnectionStatus to, String reason,
            Instant consentExpiresAt, Instant when) {
        Timestamp prazo = consentExpiresAt == null ? null : Timestamp.from(consentExpiresAt);
        return jdbc.update(APLICA, to.name(), to.name(), reason, prazo, to.name(), to.name(), Timestamp.from(when), id,
                from.name(), to.name(), prazo) == 1;
    }

    private static Linked conexao(ResultSet rs, int linha) throws SQLException {
        String chave = rs.getString("credentials_key_id");
        return new Linked(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                ConnectionStatus.valueOf(rs.getString("status")),
                chave == null ? null : new EncryptedCredential(chave, rs.getBytes("credentials_enc")));
    }
}
