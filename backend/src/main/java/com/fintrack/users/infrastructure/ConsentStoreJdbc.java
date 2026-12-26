package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.in.Consent;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.out.ConsentStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Os consentimentos por JDBC, na transação de quem chama. */
class ConsentStoreJdbc implements ConsentStore {

    // a forma de duas chaves não colide com a trava do cadastro, que usa a de uma
    private static final String TRAVA = "select pg_advisory_xact_lock(hashtext(?), hashtext(?))";

    private static final String COLUNAS = "id, purpose, policy_version, granted_at, revoked_at";

    private static final String BUSCA_VIGENTE = "select " + COLUNAS + " from consents where user_id = ? and purpose = ? "
            + "and revoked_at is null";

    private static final String INSERT = "insert into consents (id, user_id, purpose, policy_version, granted_at, "
            + "revoked_at, created_at, updated_at, created_by, version) values (?, ?, ?, ?, ?, null, ?, ?, ?, 0)";

    private static final String ENCERRA = "update consents set revoked_at = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and revoked_at is null";

    // em ordem decrescente o Postgres põe o nulo primeiro: o vigente ganha de qualquer encerrado
    private static final String ULTIMOS = "select distinct on (purpose) " + COLUNAS + " from consents "
            + "where user_id = ? order by purpose, revoked_at desc nulls first, id desc";

    private final JdbcTemplate jdbc;

    ConsentStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void travar(UUID usuario, ConsentPurpose finalidade) {
        jdbc.query(TRAVA, rs -> {
            // só o efeito da trava interessa
        }, usuario.toString(), finalidade.name());
    }

    @Override
    public Optional<Consent> buscarVigente(UUID usuario, ConsentPurpose finalidade) {
        return jdbc.query(BUSCA_VIGENTE, ConsentStoreJdbc::consentimento, usuario, finalidade.name()).stream()
                .findFirst();
    }

    @Override
    public void inserir(UUID usuario, Consent consentimento) {
        Timestamp quando = Timestamp.from(consentimento.grantedAt());
        jdbc.update(INSERT, consentimento.id(), usuario, consentimento.purpose().name(), consentimento.policyVersion(),
                quando, quando, quando, usuario);
    }

    @Override
    public void encerrar(UUID id, Instant quando) {
        Timestamp fim = Timestamp.from(quando);
        jdbc.update(ENCERRA, fim, fim, id);
    }

    @Override
    public List<Consent> ultimos(UUID usuario) {
        return jdbc.query(ULTIMOS, ConsentStoreJdbc::consentimento, usuario);
    }

    private static Consent consentimento(ResultSet rs, int linha) throws SQLException {
        Timestamp revogado = rs.getTimestamp("revoked_at");
        return new Consent(rs.getObject("id", UUID.class), ConsentPurpose.valueOf(rs.getString("purpose")),
                rs.getString("policy_version"), rs.getTimestamp("granted_at").toInstant(),
                revogado == null ? null : revogado.toInstant());
    }
}
