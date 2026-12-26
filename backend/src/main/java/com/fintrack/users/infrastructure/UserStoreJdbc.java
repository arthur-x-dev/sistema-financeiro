package com.fintrack.users.infrastructure;

import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.UserContact;
import com.fintrack.users.application.port.in.UserProfile;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.out.CredencialArmazenada;
import com.fintrack.users.application.port.out.NovoUsuario;
import com.fintrack.users.application.port.out.UserStore;
import com.github.f4b6a3.uuid.UuidCreator;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistência de {@code users} e {@code consents} por JDBC, na transação de quem chama. */
class UserStoreJdbc implements UserStore {

    /** Chave da trava de sessão do cadastro (um número fixo da aplicação). */
    private static final long TRAVA_DO_CADASTRO = 7_006_001L;

    private static final String INSERT_USUARIO = "insert into users (id, email, password_hash, display_name, roles, "
            + "status, locale, timezone, email_verified_at, created_at, updated_at, created_by, version, deleted_at) "
            + "values (?, ?, ?, ?, ?, 'ACTIVE', 'pt-BR', 'America/Sao_Paulo', null, ?, ?, null, 0, null)";

    private static final String INSERT_CONSENTIMENTO = "insert into consents (id, user_id, purpose, policy_version, "
            + "granted_at, revoked_at, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, null, ?, ?, null, 0)";

    // o cast é o que faz a comparação ser a do citext: com o parâmetro como varchar o Postgres compararia como texto
    private static final String BUSCA_POR_EMAIL = "select id, password_hash, status, roles, version from users "
            + "where email = cast(? as citext) and deleted_at is null";

    private static final String BUSCA_ATIVO = "select id, roles, version from users where id = ? "
            + "and status = 'ACTIVE' and deleted_at is null";

    private static final String BUSCA_PERFIL = "select id, email, display_name, roles, locale, timezone from users "
            + "where id = ? and status = 'ACTIVE' and deleted_at is null";

    private static final String BUSCA_CONTATO = "select id, email from users where email = cast(? as citext) "
            + "and status = 'ACTIVE' and deleted_at is null";

    private static final String TROCA_SENHA = "update users set password_hash = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and status = 'ACTIVE' and deleted_at is null returning id, email";

    // FOR SHARE barra a troca de senha até o commit, mas não a chave estrangeira de quem insere; FOR UPDATE barraria as
    // duas e daria deadlock com a rotação do refresh
    private static final String TRAVA_INALTERADO = "select id from users where id = ? and version = ? "
            + "and status = 'ACTIVE' and deleted_at is null for share";

    private final JdbcTemplate jdbc;

    UserStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void travarCadastro() {
        jdbc.query("select pg_advisory_xact_lock(?)", ps -> ps.setLong(1, TRAVA_DO_CADASTRO), rs -> {
            // só o efeito da trava interessa
        });
    }

    @Override
    public boolean existeAlgumUsuario() {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from users)", Boolean.class));
    }

    @Override
    public void inserir(NovoUsuario usuario) {
        Timestamp criadoEm = Timestamp.from(usuario.criadoEm());
        try {
            jdbc.update(INSERT_USUARIO, ps -> {
                ps.setObject(1, usuario.id());
                ps.setString(2, usuario.email());
                ps.setString(3, usuario.passwordHash());
                ps.setString(4, usuario.displayName());
                ps.setArray(5, ps.getConnection().createArrayOf("text", usuario.roles().toArray(String[]::new)));
                ps.setTimestamp(6, criadoEm);
                ps.setTimestamp(7, criadoEm);
            });
        } catch (DuplicateKeyException e) {
            // a unicidade do e-mail é do índice; a causa fica fora do corpo da resposta
            throw new ConflitoException();
        }
    }

    @Override
    public Optional<CredencialArmazenada> buscarPorEmail(String email) {
        return jdbc.query(BUSCA_POR_EMAIL, (rs, linha) -> new CredencialArmazenada(rs.getObject("id", UUID.class),
                rs.getString("password_hash"), rs.getString("status"),
                List.of((String[]) rs.getArray("roles").getArray()), rs.getLong("version")), email).stream().findFirst();
    }

    @Override
    public Optional<VerifiedUser> buscarAtivo(UUID id) {
        return jdbc.query(BUSCA_ATIVO, (rs, linha) -> new VerifiedUser(rs.getObject("id", UUID.class),
                List.of((String[]) rs.getArray("roles").getArray()), rs.getLong("version")), id).stream().findFirst();
    }

    @Override
    public Optional<UserProfile> buscarPerfil(UUID id) {
        return jdbc.query(BUSCA_PERFIL, (rs, linha) -> new UserProfile(rs.getObject("id", UUID.class),
                rs.getString("email"), rs.getString("display_name"),
                List.of((String[]) rs.getArray("roles").getArray()), rs.getString("locale"),
                rs.getString("timezone")), id).stream().findFirst();
    }

    @Override
    public Optional<UserContact> buscarContatoAtivo(String email) {
        return jdbc.query(BUSCA_CONTATO, UserStoreJdbc::contato, email).stream().findFirst();
    }

    @Override
    public Optional<UserContact> trocarSenha(UUID id, String passwordHash, Instant quando) {
        return jdbc.query(TROCA_SENHA, UserStoreJdbc::contato, passwordHash, Timestamp.from(quando), id).stream()
                .findFirst();
    }

    @Override
    public boolean travarSeInalterado(UUID id, long versao) {
        return !jdbc.queryForList(TRAVA_INALTERADO, UUID.class, id, versao).isEmpty();
    }

    private static UserContact contato(ResultSet rs, int linha) throws SQLException {
        return new UserContact(rs.getObject("id", UUID.class), rs.getString("email"));
    }

    @Override
    public void inserirConsentimento(UUID usuario, ConsentPurpose finalidade, String versaoDaPolitica,
            Instant concedidoEm) {
        Timestamp quando = Timestamp.from(concedidoEm);
        jdbc.update(INSERT_CONSENTIMENTO, UuidCreator.getTimeOrderedEpoch(concedidoEm), usuario, finalidade.name(),
                versaoDaPolitica, quando, quando, quando);
    }
}
