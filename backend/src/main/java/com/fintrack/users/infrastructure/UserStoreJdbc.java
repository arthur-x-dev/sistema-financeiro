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

    /** Chave da trava de sessão do cadastro (um número fixo da aplicação); a exclusão de conta usa a mesma. */
    static final long TRAVA_DO_CADASTRO = 7_006_001L;

    // o lower é o do banco, o mesmo que o citext aplica ao comparar; o do Java difere (Σ final, İ)
    private static final String INSERT_USUARIO = "insert into users (id, email, password_hash, display_name, roles, "
            + "status, locale, timezone, email_verified_at, created_at, updated_at, created_by, version, deleted_at) "
            + "values (?, lower(cast(? as text)), ?, ?, ?, 'ACTIVE', 'pt-BR', 'America/Sao_Paulo', null, ?, ?, null, 0, null)";

    private static final String INSERT_CONSENTIMENTO = "insert into consents (id, user_id, purpose, policy_version, "
            + "granted_at, revoked_at, created_at, updated_at, created_by, version) "
            + "values (?, ?, ?, ?, ?, null, ?, ?, null, 0)";

    /**
     * O que identifica a senha atual sem ser o hash dela. Muda só quando a senha muda, ao contrário de {@code version}, que
     * a edição do perfil também sobe.
     */
    static final String CARIMBO = "encode(sha256(convert_to(password_hash, 'UTF8')), 'hex')";

    // o cast é o que faz a comparação ser a do citext: com o parâmetro como varchar o Postgres compararia como texto
    private static final String BUSCA_POR_EMAIL = "select id, password_hash, status, roles, " + CARIMBO
            + " as carimbo from users where email = cast(? as citext) and deleted_at is null";

    private static final String BUSCA_CREDENCIAL = "select id, password_hash, status, roles, " + CARIMBO
            + " as carimbo from users where id = ? and status = 'ACTIVE' and deleted_at is null";

    private static final String BUSCA_ATIVO = "select id, roles, " + CARIMBO + " as carimbo from users where id = ? "
            + "and status = 'ACTIVE' and deleted_at is null";

    private static final String BUSCA_PERFIL = "select id, email, display_name, roles, locale, timezone, version from users "
            + "where id = ? and status = 'ACTIVE' and deleted_at is null";

    private static final String BUSCA_CONTATO = "select id, email from users where email = cast(? as citext) "
            + "and status = 'ACTIVE' and deleted_at is null";

    private static final String TROCA_SENHA = "update users set password_hash = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and status = 'ACTIVE' and deleted_at is null returning id, email";

    private static final String TROCA_SENHA_SE_INALTERADA = "update users set password_hash = ?, updated_at = ?, "
            + "version = version + 1 where id = ? and " + CARIMBO + " = ? and status = 'ACTIVE' and deleted_at is null";

    private static final String ATUALIZA_PERFIL = "update users set "
            + "display_name = coalesce(cast(? as text), display_name), locale = coalesce(cast(? as text), locale), "
            + "timezone = coalesce(cast(? as text), timezone), updated_at = ?, version = version + 1 "
            + "where id = ? and version = ? and status = 'ACTIVE' and deleted_at is null "
            + "returning id, email, display_name, roles, locale, timezone, version";

    // FOR SHARE barra a troca de senha até o commit, mas não a chave estrangeira de quem insere; FOR UPDATE barraria as
    // duas e daria deadlock com a rotação do refresh
    private static final String TRAVA_INALTERADO = "select id from users where id = ? and " + CARIMBO
            + " = ? and status = 'ACTIVE' and deleted_at is null for share";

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
        return jdbc.query(BUSCA_POR_EMAIL, UserStoreJdbc::credencial, email).stream().findFirst();
    }

    @Override
    public Optional<CredencialArmazenada> buscarCredencial(UUID id) {
        return jdbc.query(BUSCA_CREDENCIAL, UserStoreJdbc::credencial, id).stream().findFirst();
    }

    @Override
    public Optional<VerifiedUser> buscarAtivo(UUID id) {
        return jdbc.query(BUSCA_ATIVO, (rs, linha) -> new VerifiedUser(rs.getObject("id", UUID.class),
                papeis(rs), rs.getString("carimbo")), id).stream().findFirst();
    }

    @Override
    public Optional<UserProfile> buscarPerfil(UUID id) {
        return jdbc.query(BUSCA_PERFIL, UserStoreJdbc::perfil, id).stream().findFirst();
    }

    @Override
    public Optional<UserProfile> atualizarPerfil(UUID id, long versao, String displayName, String locale,
            String timezone, Instant quando) {
        return jdbc.query(ATUALIZA_PERFIL, UserStoreJdbc::perfil, displayName, locale, timezone, Timestamp.from(quando),
                id, versao).stream().findFirst();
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
    public boolean trocarSenhaSeInalterada(UUID id, String carimbo, String passwordHash, Instant quando) {
        return jdbc.update(TROCA_SENHA_SE_INALTERADA, passwordHash, Timestamp.from(quando), id, carimbo) > 0;
    }

    @Override
    public boolean travarSeInalterado(UUID id, String carimbo) {
        return !jdbc.queryForList(TRAVA_INALTERADO, UUID.class, id, carimbo).isEmpty();
    }

    private static CredencialArmazenada credencial(ResultSet rs, int linha) throws SQLException {
        return new CredencialArmazenada(rs.getObject("id", UUID.class), rs.getString("password_hash"),
                rs.getString("status"), papeis(rs), rs.getString("carimbo"));
    }

    private static UserProfile perfil(ResultSet rs, int linha) throws SQLException {
        return new UserProfile(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"),
                papeis(rs), rs.getString("locale"), rs.getString("timezone"), rs.getLong("version"));
    }

    private static List<String> papeis(ResultSet rs) throws SQLException {
        return List.of((String[]) rs.getArray("roles").getArray());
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
