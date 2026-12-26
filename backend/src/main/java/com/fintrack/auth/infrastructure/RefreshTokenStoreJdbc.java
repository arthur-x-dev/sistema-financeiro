package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.auth.application.port.out.RefreshGravado;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistência de {@code refresh_tokens} por JDBC, na transação de quem chama. */
class RefreshTokenStoreJdbc implements RefreshTokenStore {

    private static final String INSERT = "insert into refresh_tokens (id, user_id, family_id, token_hash, parent_id, "
            + "created_at, expires_at, used_at, revoked_at, revoked_reason) "
            + "values (?, ?, ?, ?, ?, ?, ?, null, null, null)";

    /**
     * A linha raiz é a trava da família: existe sempre e é uma só. Travar as linhas todas não bastaria, porque o sucessor
     * que outra transação acabou de inserir ainda não aparece.
     */
    private static final String TRAVA = "select id from refresh_tokens where parent_id is null and family_id = "
            + "(select family_id from refresh_tokens where token_hash = ?) for update";

    // comando separado da trava, de propósito: em READ COMMITTED cada comando enxerga o que já foi confirmado antes dele
    private static final String ESTADO = "select t.id, t.user_id, t.family_id, t.expires_at, t.used_at, t.revoked_at, "
            + "raiz.created_at as familia_criada_em from refresh_tokens t "
            + "join refresh_tokens raiz on raiz.family_id = t.family_id and raiz.parent_id is null "
            + "where t.token_hash = ?";

    private static final String USAR = "update refresh_tokens set used_at = ?, revoked_at = ?, "
            + "revoked_reason = 'ROTATED' where id = ?";

    private static final String REVOGAR = "update refresh_tokens set revoked_at = ?, "
            + "revoked_reason = 'REUSE_DETECTED' where family_id = ? and revoked_at is null";

    /** As raízes de todas as famílias do usuário, sempre na mesma ordem para duas chamadas não se travarem. */
    private static final String TRAVA_DO_USUARIO = "select id from refresh_tokens where user_id = ? "
            + "and parent_id is null order by id for update";

    // separado da trava pelo mesmo motivo de ESTADO: aqui já aparece o sucessor de uma rotação que estava em curso
    private static final String ENCERRAR = "update refresh_tokens set revoked_at = ?, revoked_reason = 'LOGOUT' "
            + "where user_id = ? and revoked_at is null";

    private static final String ENCERRAR_FAMILIA = "update refresh_tokens set revoked_at = ?, "
            + "revoked_reason = 'LOGOUT' where family_id = ? and revoked_at is null";

    // a família sai num comando só, por causa da FK parent_id; o array garante que o lote é escolhido uma vez
    private static final String APAGAR = "delete from refresh_tokens where family_id = any(array("
            + "select family_id from refresh_tokens group by family_id having max(expires_at) <= ? limit ?))";

    private final JdbcTemplate jdbc;

    RefreshTokenStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void inserir(NovoRefreshToken token) {
        gravar(token, null);
    }

    @Override
    public Optional<RefreshGravado> travarFamilia(byte[] hash) {
        if (jdbc.queryForList(TRAVA, UUID.class, (Object) hash).isEmpty()) {
            return Optional.empty();
        }
        return jdbc.query(ESTADO, (rs, linha) -> new RefreshGravado(rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getObject("family_id", UUID.class), instante(rs, "expires_at"),
                instante(rs, "familia_criada_em"), instante(rs, "used_at"), instante(rs, "revoked_at")), (Object) hash)
                .stream().findFirst();
    }

    @Override
    public void rotacionar(UUID usado, NovoRefreshToken sucessor) {
        Timestamp quando = Timestamp.from(sucessor.criadoEm());
        jdbc.update(USAR, quando, quando, usado);
        gravar(sucessor, usado);
    }

    @Override
    public int revogarFamilia(UUID familia, Instant quando) {
        return jdbc.update(REVOGAR, Timestamp.from(quando), familia);
    }

    @Override
    public int encerrarSessoes(UUID usuario, Instant quando) {
        jdbc.queryForList(TRAVA_DO_USUARIO, UUID.class, usuario);
        return jdbc.update(ENCERRAR, Timestamp.from(quando), usuario);
    }

    @Override
    public int encerrarFamilia(UUID familia, Instant quando) {
        return jdbc.update(ENCERRAR_FAMILIA, Timestamp.from(quando), familia);
    }

    @Override
    public int apagarFamiliasVencidas(Instant ate, int maximoDeFamilias) {
        return jdbc.update(APAGAR, Timestamp.from(ate), maximoDeFamilias);
    }

    private void gravar(NovoRefreshToken token, UUID pai) {
        jdbc.update(INSERT, token.id(), token.usuario(), token.familia(), token.hash(), pai,
                Timestamp.from(token.criadoEm()), Timestamp.from(token.expiraEm()));
    }

    private static Instant instante(ResultSet rs, String coluna) throws SQLException {
        Timestamp valor = rs.getTimestamp(coluna);
        return valor == null ? null : valor.toInstant();
    }
}
