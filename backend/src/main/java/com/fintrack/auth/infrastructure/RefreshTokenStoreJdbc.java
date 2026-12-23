package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistência de {@code refresh_tokens} por JDBC, na transação de quem chama. */
class RefreshTokenStoreJdbc implements RefreshTokenStore {

    private static final String INSERT = "insert into refresh_tokens (id, user_id, family_id, token_hash, parent_id, "
            + "created_at, expires_at, used_at, revoked_at, revoked_reason) "
            + "values (?, ?, ?, ?, null, ?, ?, null, null, null)";

    private final JdbcTemplate jdbc;

    RefreshTokenStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void inserir(NovoRefreshToken token) {
        jdbc.update(INSERT, token.id(), token.usuario(), token.familia(), token.hash(),
                Timestamp.from(token.criadoEm()), Timestamp.from(token.expiraEm()));
    }
}
