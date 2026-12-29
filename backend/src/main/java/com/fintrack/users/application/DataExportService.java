package com.fintrack.users.application;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import com.fintrack.users.application.port.in.FindDataExport;
import com.fintrack.users.application.port.in.ProcessDataExports;
import com.fintrack.users.application.port.in.RequestDataExport;
import com.fintrack.users.application.port.in.RequestDataExportCommand;
import com.fintrack.users.application.port.out.ColetorDeDados;
import com.fintrack.users.application.port.out.DataExportStore;
import com.fintrack.users.application.port.out.DataExportStore.PedidoPendente;
import com.fintrack.users.application.port.out.UserStore;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * A exportação dos próprios dados. O pedido só enfileira; o job monta o JSON e, na mesma transação em que o grava, apaga os
 * exports atendidos antes, para haver no máximo uma cópia pronta por usuário.
 */
public final class DataExportService implements RequestDataExport, FindDataExport, ProcessDataExports {

    static final String ACAO_PEDIDO = "DATA_EXPORT_REQUESTED";
    static final String TIPO_DA_ENTIDADE = "data_export";
    private static final Duration VALIDADE = Duration.ofDays(7);
    private static final Logger LOG = LoggerFactory.getLogger(DataExportService.class);

    private final DataExportStore exportacoes;
    private final ColetorDeDados coletor;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final UserStore usuarios;

    public DataExportService(DataExportStore exportacoes, ColetorDeDados coletor, TrilhaDeAuditoria trilha,
            Clock clock, TransactionOperations transacao, UserStore usuarios) {
        this.exportacoes = Objects.requireNonNull(exportacoes);
        this.coletor = Objects.requireNonNull(coletor);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.usuarios = Objects.requireNonNull(usuarios);
    }

    @Override
    public DataExport request(RequestDataExportCommand comando) {
        return transacao.execute(status -> pedir(comando));
    }

    @Override
    public DataExport find(UUID usuario, UUID id) {
        Instant agora = clock.instant();
        // o prazo vale na leitura, com ou sem o expurgo ter passado
        return exportacoes.buscar(usuario, id)
                .filter(e -> e.expiresAt() == null || e.expiresAt().isAfter(agora))
                .orElseThrow(RecursoNaoEncontradoException::new);
    }

    @Override
    public void process() {
        exportacoes.pendentes().forEach(this::atender);
        exportacoes.apagarVencidos(clock.instant());
    }

    private DataExport pedir(RequestDataExportCommand comando) {
        // travada até o commit: a troca de senha em curso é esperada e recusa o pedido, a que chega depois espera por ele
        if (!usuarios.travarSeInalterado(comando.usuario(), comando.carimbo())) {
            throw new SenhaAtualIncorretaException();
        }
        // em laço: o job pode atender o pendente do vencedor entre a inserção recusada e a releitura
        while (true) {
            Optional<DataExport> pendente = exportacoes.buscarPendente(comando.usuario());
            if (pendente.isPresent()) {
                return pendente.get();
            }
            Instant agora = agora();
            DataExport novo = new DataExport(UuidCreator.getTimeOrderedEpoch(agora), DataExportStatus.PENDING, agora,
                    null, null, null);
            if (exportacoes.inserirPendente(comando.usuario(), novo)) {
                trilha.registrar(new EventoDeAuditoria(comando.usuario(), ACAO_PEDIDO, TIPO_DA_ENTIDADE, novo.id(),
                        comando.ip(), Map.of()));
                return novo;
            }
        }
    }

    /**
     * A falha de um não para a fila, nem um {@link Error}: um export que estoure a memória travaria os outros a cada rodada.
     * O log leva só o id: a mensagem da exceção pode ter dado pessoal.
     */
    private void atender(PedidoPendente pedido) {
        try {
            String dados = coletor.coletar(pedido.usuario());
            transacao.executeWithoutResult(status -> {
                Instant agora = agora();
                exportacoes.concluir(pedido.id(), dados, agora, agora.plus(VALIDADE));
                exportacoes.apagarAnteriores(pedido.usuario(), pedido.id());
            });
        } catch (RuntimeException | Error e) {
            LOG.warn("falha ao gerar a exportacao {}", pedido.id());
            marcarFalha(pedido.id());
        }
    }

    private void marcarFalha(UUID id) {
        try {
            transacao.executeWithoutResult(status -> {
                Instant agora = agora();
                exportacoes.falhar(id, agora, agora.plus(VALIDADE));
            });
        } catch (RuntimeException | Error e) {
            // continua pendente: a rodada seguinte tenta de novo
            LOG.warn("falha ao marcar a exportacao {} como falha", id);
        }
    }

    /** Em microssegundos, o que o banco guarda. */
    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
