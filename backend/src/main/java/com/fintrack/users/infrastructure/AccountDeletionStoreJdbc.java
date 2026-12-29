package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.out.AccountDeletionStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** A exclusão de contas por JDBC, na transação de quem chama. */
class AccountDeletionStoreJdbc implements AccountDeletionStore {

    private static final String SEM_ADMINISTRADOR = "select exists (select 1 from users where id = ? "
            + "and 'ADMIN' = any(roles) and status = 'ACTIVE' and deleted_at is null) "
            + "and not exists (select 1 from users where id <> ? and 'ADMIN' = any(roles) and status = 'ACTIVE' "
            + "and deleted_at is null) "
            + "and exists (select 1 from users where id <> ? and deleted_at is null)";

    // o UPDATE trava a linha: o login em curso, que a segura com FOR SHARE, termina antes, e o seguinte relê o estado
    private static final String MARCA = "update users set status = 'PENDING_DELETION', deleted_at = ?, "
            + "updated_at = ?, version = version + 1 where id = ? and status = 'ACTIVE' and deleted_at is null";

    // um comando à parte do UPDATE, sobre a linha que ele travou: sem FOR SHARE antes, que travaria duas exclusões juntas
    private static final String SENHA_INALTERADA = "select exists (select 1 from users where id = ? and "
            + UserStoreJdbc.CARIMBO + " = ?)";

    private static final String VENCIDAS = "select id from users where status = 'PENDING_DELETION' "
            + "and deleted_at <= ? order by deleted_at, id";

    // FOR UPDATE relê a linha depois de esperar: a conta que outra instância apagou não volta
    private static final String TRAVA_VENCIDA = "select u.id, case when exists (select 1 from users o "
            + "where o.email = u.email and o.id <> u.id and o.deleted_at is null) then null else u.email::text end "
            + "as email_livre from users u where u.id = ? and u.status = 'PENDING_DELETION' and u.deleted_at <= ? "
            + "for update of u";

    private static final String APAGA_EXPORTACOES = "delete from data_exports where user_id = ?";

    private static final String APAGA_CONSENTIMENTOS = "delete from consents where user_id = ?";

    private static final String APAGA_USUARIO = "delete from users where id = ?";

    private final JdbcTemplate jdbc;

    AccountDeletionStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void travarAdministracao() {
        jdbc.query("select pg_advisory_xact_lock(?)", ps -> ps.setLong(1, UserStoreJdbc.TRAVA_DO_CADASTRO), rs -> {
            // só o efeito da trava interessa
        });
    }

    @Override
    public boolean deixariaSemAdministrador(UUID usuario) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(SEM_ADMINISTRADOR, Boolean.class, usuario, usuario, usuario));
    }

    @Override
    public boolean marcar(UUID usuario, Instant quando) {
        Timestamp momento = Timestamp.from(quando);
        return jdbc.update(MARCA, momento, momento, usuario) == 1;
    }

    @Override
    public boolean senhaInalterada(UUID usuario, String carimbo) {
        return Boolean.TRUE.equals(jdbc.queryForObject(SENHA_INALTERADA, Boolean.class, usuario, carimbo));
    }

    @Override
    public void apagarExportacoes(UUID usuario) {
        jdbc.update(APAGA_EXPORTACOES, usuario);
    }

    @Override
    public List<UUID> vencidas(Instant ate) {
        return jdbc.queryForList(VENCIDAS, UUID.class, Timestamp.from(ate));
    }

    @Override
    public Optional<ContaVencida> travarVencida(UUID usuario, Instant ate) {
        return jdbc.query(TRAVA_VENCIDA, (rs, linha) -> new ContaVencida(rs.getObject("id", UUID.class),
                rs.getString("email_livre")), usuario, Timestamp.from(ate)).stream().findFirst();
    }

    @Override
    public void apagar(UUID usuario) {
        apagarExportacoes(usuario);
        jdbc.update(APAGA_CONSENTIMENTOS, usuario);
        jdbc.update(APAGA_USUARIO, usuario);
    }
}
