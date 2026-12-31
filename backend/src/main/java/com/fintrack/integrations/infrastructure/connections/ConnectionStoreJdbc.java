package com.fintrack.integrations.infrastructure.connections;

import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.application.port.out.ConnectionStore;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** As conexões por JDBC, na transação de quem chama. O SQL é só de constantes. */
class ConnectionStoreJdbc implements ConnectionStore {

    private static final String INSERE = "insert into bank_connections (id, user_id, institution_id, provider, "
            + "status, created_at, updated_at, created_by, version) values (?, ?, ?, ?, ?, ?, ?, ?, 0)";

    private static final String GRAVA_O_COMECO = "update bank_connections set provider_connection_ref = ?, "
            + "credentials_enc = ?, credentials_key_id = ?, updated_at = ?, version = version + 1 "
            + "where id = ? and status = 'PENDING' and deleted_at is null";

    private static final String MUDA_O_ESTADO = "update bank_connections set status = ?, status_reason = ?, "
            + "updated_at = ?, version = version + 1 where id = ? and status = ? and deleted_at is null";

    private static final String COLUNAS = "select id, institution_id, provider, status, status_reason, "
            + "consent_expires_at, last_synced_at, created_at";

    private static final String VIVAS = " from bank_connections where user_id = ? and deleted_at is null";

    private static final String DO_ESTADO = VIVAS + " and (cast(? as text) is null or status = ?)";

    private static final String LE = COLUNAS + VIVAS + " and id = ?";

    private static final String LISTA_CRESCENTE = COLUNAS + DO_ESTADO
            + " order by created_at asc, id asc limit ? offset ?";

    private static final String LISTA_DECRESCENTE = COLUNAS + DO_ESTADO
            + " order by created_at desc, id asc limit ? offset ?";

    private static final String CONTA = "select count(*)" + DO_ESTADO;

    private final JdbcTemplate jdbc;

    ConnectionStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID userId, ConnectionView c) {
        Timestamp criada = Timestamp.from(c.createdAt());
        try {
            jdbc.update(INSERE, c.id(), userId, c.institutionId(), c.provider(), c.status().name(), criada, criada,
                    userId);
        } catch (DataIntegrityViolationException e) {
            // o nome da restrição é o que distingue as recusas; a linha aqui não leva segredo nem referência
            String causa = String.valueOf(e.getMostSpecificCause().getMessage());
            if (causa.contains("\"ux_bank_connections_pending\"")) {
                throw new ConflitoException();
            }
            if (causa.contains("\"fk_bank_connections_institution\"")) {
                throw new CampoInvalidoException("institutionId", "validation.instituicao");
            }
            throw e;
        }
    }

    @Override
    public boolean saveStart(UUID id, String providerRef, EncryptedCredential credential, Instant when) {
        try {
            return jdbc.update(GRAVA_O_COMECO, providerRef, credential == null ? null : credential.data(),
                    credential == null ? null : credential.kid(), Timestamp.from(when), id) == 1;
        } catch (DataIntegrityViolationException e) {
            // sem a causa: o texto do banco repete a referência do provedor, e o que sai daqui vai ao log
            throw new IllegalStateException("violacao ao gravar o comeco da conexao " + id);
        }
    }

    @Override
    public boolean changeStatus(UUID id, ConnectionStatus from, ConnectionStatus to, String reason, Instant when) {
        return jdbc.update(MUDA_O_ESTADO, to.name(), reason, Timestamp.from(when), id, from.name()) == 1;
    }

    @Override
    public Optional<ConnectionView> find(UUID userId, UUID id) {
        return jdbc.query(LE, ConnectionStoreJdbc::conexao, userId, id).stream().findFirst();
    }

    @Override
    public Pagina<ConnectionView> list(UUID userId, ConnectionStatus status, PedidoDePagina page) {
        String estado = status == null ? null : status.name();
        String consulta = page.direcao() == PedidoDePagina.Direcao.DESC ? LISTA_DECRESCENTE : LISTA_CRESCENTE;
        List<ConnectionView> achadas = jdbc.query(consulta, ConnectionStoreJdbc::conexao, userId, estado, estado,
                page.size(), page.offset());
        long total = Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class, userId, estado, estado));
        return Pagina.de(achadas, page, total);
    }

    private static ConnectionView conexao(ResultSet rs, int linha) throws SQLException {
        return new ConnectionView(rs.getObject("id", UUID.class), rs.getObject("institution_id", UUID.class),
                rs.getString("provider"), ConnectionStatus.valueOf(rs.getString("status")),
                rs.getString("status_reason"), instante(rs, "consent_expires_at"), instante(rs, "last_synced_at"),
                instante(rs, "created_at"));
    }

    private static Instant instante(ResultSet rs, String coluna) throws SQLException {
        Timestamp valor = rs.getTimestamp(coluna);
        return valor == null ? null : valor.toInstant();
    }
}
