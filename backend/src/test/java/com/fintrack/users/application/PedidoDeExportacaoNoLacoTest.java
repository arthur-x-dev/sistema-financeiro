package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import com.fintrack.users.application.port.in.RequestDataExportCommand;
import com.fintrack.users.application.port.out.DataExportStore;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0037 (reforço da M-0014): o job atende o pendente do vencedor entre a inserção recusada e a releitura. */
class PedidoDeExportacaoNoLacoTest {

    private final List<DataExport> tentativas = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();

    private final DataExportStore armazenamento = new DataExportStore() {
        @Override
        public Optional<DataExport> buscarPendente(UUID usuario) {
            // o do vencedor nunca é visto: já saiu de PENDING quando a releitura chega
            return Optional.empty();
        }

        @Override
        public boolean inserirPendente(UUID usuario, DataExport pedido) {
            tentativas.add(pedido);
            return tentativas.size() > 1;
        }

        @Override
        public Optional<DataExport> buscar(UUID usuario, UUID id) {
            throw new AssertionError("o pedido não busca por id");
        }

        @Override
        public List<PedidoPendente> pendentes() {
            throw new AssertionError("o pedido não lê a fila");
        }

        @Override
        public void concluir(UUID id, String dados, Instant quando, Instant expira) {
            throw new AssertionError("o pedido não conclui");
        }

        @Override
        public void falhar(UUID id, Instant quando, Instant expira) {
            throw new AssertionError("o pedido não marca falha");
        }

        @Override
        public void apagarAnteriores(UUID usuario, UUID atual) {
            throw new AssertionError("o pedido não apaga");
        }

        @Override
        public int apagarVencidos(Instant agora) {
            throw new AssertionError("o pedido não expurga");
        }
    };

    @Test
    void deve_inserir_de_novo_quando_o_pendente_do_vencedor_sai_antes_da_releitura() {
        // prova: o perdedor não fica sem pedido · mata: uma tentativa só, seguida de `buscarPendente().orElseThrow()`;
        // devolver o que não foi gravado; auditar a tentativa recusada
        UUID usuario = UUID.randomUUID();
        UserStore usuarios = mock(UserStore.class);
        when(usuarios.travarSeInalterado(usuario, "test-carimbo")).thenReturn(true);
        DataExportService servico = new DataExportService(armazenamento, dono -> "{}", auditados::add,
                new TestClock(), new TransactionOperations() {
                    @Override
                    public <T> T execute(TransactionCallback<T> acao) {
                        return acao.doInTransaction(new SimpleTransactionStatus());
                    }
                }, usuarios);

        DataExport pedido = servico.request(new RequestDataExportCommand(usuario, "test-carimbo", "203.0.113.7"));

        assertThat(tentativas).hasSize(2);
        assertThat(pedido).isEqualTo(tentativas.get(1));
        assertThat(pedido.status()).isEqualTo(DataExportStatus.PENDING);
        assertThat(auditados).singleElement()
                .satisfies(a -> assertThat(a.idDaEntidade()).isEqualTo(pedido.id()));
    }
}
