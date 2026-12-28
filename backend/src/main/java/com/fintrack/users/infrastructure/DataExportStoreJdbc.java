package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import com.fintrack.users.application.port.out.DataExportStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Os pedidos de exportação por JDBC, na transação de quem chama. Toda leitura de um export filtra pelo dono. */
class DataExportStoreJdbc implements DataExportStore {

    private static final String COLUNAS = "id, status, requested_at, completed_at, expires_at, content::text as content";

    private static final String BUSCA_PENDENTE = "select " + COLUNAS + " from data_exports where user_id = ? "
            + "and status = 'PENDING'";

    private static final String BUSCA = "select " + COLUNAS + " from data_exports where user_id = ? and id = ?";

    // o alvo é o índice único parcial: quem perde a corrida não recebe exceção, e a transação segue
    private static final String INSERT = "insert into data_exports (id, user_id, status, requested_at) "
            + "values (?, ?, 'PENDING', ?) on conflict (user_id) where status = 'PENDING' do nothing";

    private static final String PENDENTES = "select id, user_id from data_exports where status = 'PENDING' "
            + "order by requested_at, id";

    private static final String CONCLUI = "update data_exports set status = 'READY', content = ?::jsonb, "
            + "completed_at = ?, expires_at = ? where id = ? and status = 'PENDING'";

    private static final String FALHA = "update data_exports set status = 'FAILED', completed_at = ?, expires_at = ? "
            + "where id = ? and status = 'PENDING'";

    private static final String APAGA_ANTERIORES = "delete from data_exports where user_id = ? and id <> ? "
            + "and status in ('READY', 'FAILED')";

    private static final String APAGA_VENCIDOS = "delete from data_exports where expires_at <= ?";

    private final JdbcTemplate jdbc;

    DataExportStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<DataExport> buscarPendente(UUID usuario) {
        return jdbc.query(BUSCA_PENDENTE, DataExportStoreJdbc::export, usuario).stream().findFirst();
    }

    @Override
    public boolean inserirPendente(UUID usuario, DataExport pedido) {
        return jdbc.update(INSERT, pedido.id(), usuario, Timestamp.from(pedido.requestedAt())) == 1;
    }

    @Override
    public Optional<DataExport> buscar(UUID usuario, UUID id) {
        return jdbc.query(BUSCA, DataExportStoreJdbc::export, usuario, id).stream().findFirst();
    }

    @Override
    public List<PedidoPendente> pendentes() {
        return jdbc.query(PENDENTES, (rs, linha) -> new PedidoPendente(rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class)));
    }

    @Override
    public void concluir(UUID id, String dados, Instant quando, Instant expira) {
        // já atendido por outra instância: falha, para a transação não apagar os anteriores em nome dele
        if (jdbc.update(CONCLUI, dados, Timestamp.from(quando), Timestamp.from(expira), id) != 1) {
            throw new IllegalStateException("a exportacao nao estava mais pendente");
        }
    }

    @Override
    public void falhar(UUID id, Instant quando, Instant expira) {
        jdbc.update(FALHA, Timestamp.from(quando), Timestamp.from(expira), id);
    }

    @Override
    public void apagarAnteriores(UUID usuario, UUID atual) {
        jdbc.update(APAGA_ANTERIORES, usuario, atual);
    }

    @Override
    public int apagarVencidos(Instant agora) {
        return jdbc.update(APAGA_VENCIDOS, Timestamp.from(agora));
    }

    private static DataExport export(ResultSet rs, int linha) throws SQLException {
        return new DataExport(rs.getObject("id", UUID.class), DataExportStatus.valueOf(rs.getString("status")),
                instante(rs, "requested_at"), instante(rs, "completed_at"), instante(rs, "expires_at"),
                rs.getString("content"));
    }

    private static Instant instante(ResultSet rs, String coluna) throws SQLException {
        Timestamp valor = rs.getTimestamp(coluna);
        return valor == null ? null : valor.toInstant();
    }
}
