package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistência de {@code password_reset_tokens} por JDBC, na transação de quem chama. */
class PasswordResetTokenStoreJdbc implements PasswordResetTokenStore {

    /** Primeira metade da trava de sessão (a segunda é o usuário); a do cadastro usa outra forma e não se mistura. */
    private static final int TRAVA_DA_REDEFINICAO = 7_011;

    // sem ela, dois pedidos juntos não veriam a linha um do outro e o segundo bateria no índice único
    private static final String TRAVA = "select pg_advisory_xact_lock(?, hashtext(?))";

    private static final String INVALIDA = "update password_reset_tokens set used_at = ? where user_id = ? "
            + "and used_at is null";

    private static final String INSERT = "insert into password_reset_tokens (id, user_id, token_hash, expires_at, "
            + "used_at) values (?, ?, ?, ?, null)";

    private static final String CONSOME = "update password_reset_tokens set used_at = ? where token_hash = ? "
            + "and used_at is null and expires_at > ? returning user_id";

    // o array garante que o lote é escolhido uma vez só, antes do DELETE
    private static final String APAGAR = "delete from password_reset_tokens where id = any(array("
            + "select id from password_reset_tokens where expires_at <= ? limit ?))";

    private final JdbcTemplate jdbc;

    PasswordResetTokenStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void substituir(NovoTokenDeReset token) {
        jdbc.query(TRAVA, rs -> {
            // só o efeito da trava interessa
        }, TRAVA_DA_REDEFINICAO, token.usuario().toString());
        invalidar(token.usuario(), token.criadoEm());
        jdbc.update(INSERT, token.id(), token.usuario(), token.hash(), Timestamp.from(token.expiraEm()));
    }

    @Override
    public Optional<UUID> consumir(byte[] hash, Instant agora) {
        Timestamp quando = Timestamp.from(agora);
        return jdbc.queryForList(CONSOME, UUID.class, quando, hash, quando).stream().findFirst();
    }

    @Override
    public int invalidar(UUID usuario, Instant quando) {
        return jdbc.update(INVALIDA, Timestamp.from(quando), usuario);
    }

    @Override
    public int apagarVencidos(Instant ate, int maximo) {
        return jdbc.update(APAGAR, Timestamp.from(ate), maximo);
    }
}
