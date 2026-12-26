package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistência de {@code revoked_access_tokens} por JDBC. */
class AccessTokensRevogadosJdbc implements AccessTokensRevogados {

    private static final String INSERT = "insert into revoked_access_tokens (jti, expires_at) values (?, ?) "
            + "on conflict (jti) do nothing";

    private static final String EXISTE = "select exists (select 1 from revoked_access_tokens where jti = ?)";

    // o array garante que o lote é escolhido uma vez só, antes do DELETE
    private static final String APAGAR = "delete from revoked_access_tokens where jti = any(array("
            + "select jti from revoked_access_tokens where expires_at <= ? order by expires_at limit ?))";

    private final JdbcTemplate jdbc;

    AccessTokensRevogadosJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean gravar(UUID jti, Instant expiraEm) {
        return jdbc.update(INSERT, jti, Timestamp.from(expiraEm)) > 0;
    }

    @Override
    public boolean existe(UUID jti) {
        return Boolean.TRUE.equals(jdbc.queryForObject(EXISTE, Boolean.class, jti));
    }

    @Override
    public int apagarVencidos(Instant ate, int maximo) {
        return jdbc.update(APAGAR, Timestamp.from(ate), maximo);
    }
}
