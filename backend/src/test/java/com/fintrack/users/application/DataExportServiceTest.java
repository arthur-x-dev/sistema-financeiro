package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import com.fintrack.users.application.port.in.RequestDataExportCommand;
import com.fintrack.users.application.port.out.ColetorDeDados;
import com.fintrack.users.application.port.out.DataExportStore;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0014, a exportação no caso de uso: o que se grava, o que se audita, o que vence e o que a falha deixa. */
@Tag("lgpd")
@Tag("seguranca")
class DataExportServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final String IP = "203.0.113.7";
    private static final String DADOS = "{\"users\":[{\"email\":\"test-marcador-do-export@exemplo.com\"}]}";
    private static final Duration SETE_DIAS = Duration.ofDays(7);
    /** Com nanossegundos: o banco guarda microssegundos. */
    private static final Instant INICIO = Instant.parse("2026-03-04T05:06:07.123456789Z");

    private record Linha(UUID dono, DataExport export) {
    }

    /** Anda um segundo a cada leitura: duas leituras onde a regra pede uma aparecem. */
    private static final class Relogio extends Clock {
        private Instant agora = INICIO;

        @Override
        public Instant instant() {
            Instant lido = agora;
            agora = agora.plusSeconds(1);
            return lido;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zona) {
            return this;
        }
    }

    private final Relogio relogio = new Relogio();
    private final Map<UUID, Linha> linhas = new LinkedHashMap<>();
    private final List<String> diario = new ArrayList<>();
    private final List<String> diarioDaSenha = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<UUID> coletados = new ArrayList<>();
    private boolean emTransacao;
    private int transacoes;
    /** O que o job escreveu, e em qual transação (0 = fora de qualquer uma). */
    private final List<String> escritas = new ArrayList<>();
    private UUID apagamentoQuebraPara;
    private DataExport vencedorDaCorrida;
    private UUID coletaQuebraPara;
    private UUID gravacaoQuebraPara;
    /** Um {@code Error}, que não é {@code RuntimeException}: a memória que acaba num export enorme. */
    private UUID coletaEstouraPara;
    private UUID gravacaoEstouraPara;
    private UUID apagamentoEstouraPara;
    private UUID marcacaoEstouraPara;

    private final DataExportStore armazenamento = new DataExportStore() {
        @Override
        public Optional<DataExport> buscarPendente(UUID usuario) {
            return linhas.values().stream().filter(l -> l.dono().equals(usuario)).map(Linha::export)
                    .filter(e -> e.status() == DataExportStatus.PENDING).findFirst();
        }

        @Override
        public boolean inserirPendente(UUID usuario, DataExport pedido) {
            diario.add(emTransacao ? "inserir" : "inserir fora da transacao");
            if (vencedorDaCorrida != null) {
                linhas.put(vencedorDaCorrida.id(), new Linha(usuario, vencedorDaCorrida));
                return false;
            }
            linhas.put(pedido.id(), new Linha(usuario, pedido));
            return true;
        }

        @Override
        public Optional<DataExport> buscar(UUID usuario, UUID id) {
            return Optional.ofNullable(linhas.get(id)).filter(l -> l.dono().equals(usuario)).map(Linha::export);
        }

        @Override
        public List<PedidoPendente> pendentes() {
            return linhas.values().stream().filter(l -> l.export().status() == DataExportStatus.PENDING)
                    .map(l -> new PedidoPendente(l.export().id(), l.dono())).toList();
        }

        @Override
        public void concluir(UUID id, String dados, Instant quando, Instant expira) {
            escritas.add("concluir " + (emTransacao ? transacoes : 0));
            Linha l = linhas.get(id);
            if (l.dono().equals(gravacaoQuebraPara)) {
                throw new IllegalStateException("falha ao gravar " + dados);
            }
            if (l.dono().equals(gravacaoEstouraPara)) {
                throw new OutOfMemoryError("sem memoria ao gravar " + dados);
            }
            linhas.put(id, new Linha(l.dono(), new DataExport(id, DataExportStatus.READY, l.export().requestedAt(),
                    quando, expira, dados)));
        }

        @Override
        public void falhar(UUID id, Instant quando, Instant expira) {
            Linha l = linhas.get(id);
            if (l.dono().equals(marcacaoEstouraPara)) {
                throw new OutOfMemoryError("sem memoria ao marcar " + DADOS);
            }
            linhas.put(id, new Linha(l.dono(), new DataExport(id, DataExportStatus.FAILED, l.export().requestedAt(),
                    quando, expira, null)));
        }

        @Override
        public void apagarAnteriores(UUID usuario, UUID atual) {
            escritas.add("apagarAnteriores " + (emTransacao ? transacoes : 0));
            if (usuario.equals(apagamentoQuebraPara)) {
                throw new IllegalStateException("falha ao apagar test-marcador-do-export@exemplo.com");
            }
            if (usuario.equals(apagamentoEstouraPara)) {
                throw new OutOfMemoryError("sem memoria ao apagar " + DADOS);
            }
            linhas.values().removeIf(l -> l.dono().equals(usuario) && !l.export().id().equals(atual)
                    && l.export().status() != DataExportStatus.PENDING);
        }

        @Override
        public int apagarVencidos(Instant agora) {
            int antes = linhas.size();
            linhas.values().removeIf(l -> l.export().expiresAt() != null && !l.export().expiresAt().isAfter(agora));
            return antes - linhas.size();
        }
    };

    private final ColetorDeDados coletor = usuario -> {
        coletados.add(usuario);
        if (usuario.equals(coletaQuebraPara)) {
            throw new IllegalStateException("falha com test-marcador-do-export@exemplo.com");
        }
        if (usuario.equals(coletaEstouraPara)) {
            throw new OutOfMemoryError("sem memoria com " + DADOS);
        }
        return DADOS;
    };

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            transacoes++;
            Map<UUID, Linha> antes = new LinkedHashMap<>(linhas);
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } catch (RuntimeException | Error e) {
                linhas.clear();
                linhas.putAll(antes);
                throw e;
            } finally {
                emTransacao = false;
            }
        }
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        diario.add(emTransacao ? "auditar" : "auditar fora da transacao");
        auditados.add(evento);
    };

    private static final String CARIMBO = "test-carimbo";
    /** A senha conferida em {@code auth} ainda é a da conta; o caso que a muda troca isto. */
    private boolean senhaInalterada = true;
    private final UserStore usuarios = mock(UserStore.class, chamada -> {
        if (!chamada.getMethod().getName().equals("travarSeInalterado")) {
            throw new AssertionError("chamada inesperada a users: " + chamada.getMethod().getName());
        }
        diarioDaSenha.add(chamada.getArgument(0) + " " + chamada.getArgument(1) + " "
                + (emTransacao ? transacoes : 0) + " inseridos=" + diario.size());
        return senhaInalterada;
    });

    private final DataExportService servico =
            new DataExportService(armazenamento, coletor, trilha, relogio, transacao, usuarios);

    private final Logger log = (Logger) LoggerFactory.getLogger(DataExportService.class);
    private final ListAppender<ILoggingEvent> registros = new ListAppender<>();

    @BeforeEach
    void ouvirOLog() {
        registros.start();
        log.addAppender(registros);
    }

    @AfterEach
    void soltarOLog() {
        log.detachAppender(registros);
    }

    private DataExport pedir(UUID usuario) {
        return servico.request(new RequestDataExportCommand(usuario, CARIMBO, IP));
    }

    @Test
    void deve_reconferir_a_senha_com_a_linha_travada_antes_de_gravar_o_pedido() {
        // prova: a senha vale no momento do efeito · mata: sem reconferência; fora da transação; depois de inserir
        pedir(ANA);

        assertThat(diarioDaSenha).containsExactly(ANA + " " + CARIMBO + " 1 inseridos=0");
        assertThat(diario).containsExactly("inserir", "auditar");
    }

    @Test
    void deve_recusar_sem_gravar_quando_a_senha_mudou_depois_de_conferida() {
        // prova: senha trocada no meio não abre pedido · mata: reconferência ignorada
        senhaInalterada = false;

        assertThatThrownBy(() -> pedir(ANA)).isInstanceOf(SenhaAtualIncorretaException.class);

        assertThat(linhas).isEmpty();
        assertThat(auditados).isEmpty();
    }

    @Test
    void nao_deve_entregar_o_id_do_pendente_quando_a_senha_mudou_depois_de_conferida() {
        // prova: a senha vale também para o pedido repetido · mata: devolver o pendente antes de reconferir
        DataExport pendente = pedir(ANA);
        senhaInalterada = false;

        assertThatThrownBy(() -> pedir(ANA)).isInstanceOf(SenhaAtualIncorretaException.class);

        assertThat(linhas).containsOnlyKeys(pendente.id());
        assertThat(auditados).hasSize(1);
    }

    @Test
    void deve_gravar_o_pedido_pendente_e_auditar_na_mesma_transacao() {
        // prova: o pedido nasce PENDING, com trilha · mata: sem auditoria; auditoria fora da transação; nanossegundos;
        // id que não é UUID v7; já nascer com prazo
        DataExport e = pedir(ANA);

        assertThat(e.status()).isEqualTo(DataExportStatus.PENDING);
        assertThat(e.id().version()).isEqualTo(7);
        assertThat(e.requestedAt()).isEqualTo(Instant.parse("2026-03-04T05:06:07.123456Z"));
        assertThat(e.completedAt()).isNull();
        assertThat(e.expiresAt()).isNull();
        assertThat(e.data()).isNull();
        assertThat(linhas.get(e.id())).isEqualTo(new Linha(ANA, e));
        assertThat(diario).containsExactly("inserir", "auditar");
        assertThat(auditados).singleElement().satisfies(a -> {
            assertThat(a.ator()).isEqualTo(ANA);
            assertThat(a.acao()).isEqualTo("DATA_EXPORT_REQUESTED");
            assertThat(a.tipoDaEntidade()).isEqualTo("data_export");
            assertThat(a.idDaEntidade()).isEqualTo(e.id());
            assertThat(a.ip()).isEqualTo(IP);
        });
        assertThat(coletados).as("quem monta é o job, não o pedido").isEmpty();
    }

    @Test
    void deve_devolver_o_pedido_que_ja_esta_pendente_sem_gravar_nem_auditar() {
        // prova: repetir o POST não enfileira outro · mata: uma linha por POST; auditoria do pedido repetido
        DataExport primeiro = pedir(ANA);

        assertThat(pedir(ANA)).isEqualTo(primeiro);

        assertThat(linhas).hasSize(1);
        assertThat(auditados).hasSize(1);
        assertThat(pedir(BIA).id()).isNotEqualTo(primeiro.id());
    }

    @Test
    void deve_devolver_o_pedido_de_quem_chegou_antes_quando_a_insercao_perde_a_corrida() {
        // prova: o perdedor responde com o do vencedor · mata: ignorar o false e devolver um id que não existe;
        // auditar o que não gravou
        vencedorDaCorrida = new DataExport(UUID.fromString("0198a1b2-0000-7000-8000-000000000001"),
                DataExportStatus.PENDING, INICIO, null, null, null);

        assertThat(pedir(ANA)).isEqualTo(vencedorDaCorrida);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_abrir_um_pedido_novo_quando_o_anterior_ja_foi_atendido() {
        // prova: só o pendente é reaproveitado · mata: devolver para sempre o primeiro export
        DataExport primeiro = pedir(ANA);
        servico.process();

        DataExport segundo = pedir(ANA);

        assertThat(segundo.id()).isNotEqualTo(primeiro.id());
        assertThat(segundo.status()).isEqualTo(DataExportStatus.PENDING);
    }

    @Test
    void deve_montar_o_export_do_dono_com_prazo_de_sete_dias() {
        // prova: cada pedido recebe os dados do seu dono; fim e prazo saem da mesma leitura · mata: coletar de outro;
        // prazo contado do pedido; duas leituras do relógio
        DataExport pedido = pedir(ANA);
        relogio.agora = INICIO.plus(Duration.ofHours(1));

        servico.process();

        DataExport pronto = servico.find(ANA, pedido.id());
        assertThat(coletados).containsExactly(ANA);
        assertThat(pronto.status()).isEqualTo(DataExportStatus.READY);
        assertThat(pronto.data()).isEqualTo(DADOS);
        assertThat(pronto.completedAt()).isAfterOrEqualTo(Instant.parse("2026-03-04T06:06:07.123456Z"));
        assertThat(pronto.completedAt().getNano() % 1000).isZero();
        assertThat(pronto.expiresAt()).isEqualTo(pronto.completedAt().plus(SETE_DIAS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"coleta", "gravacao", "apagamento"})
    void deve_marcar_como_falho_so_o_que_quebrou_sem_perder_o_export_anterior(String onde) {
        // prova: um export ruim não trava a fila, não fica pendente e não leva o que já estava pronto · mata: a exceção
        // sobe e para o laço; try só em volta da coleta; FAILED sem prazo (nunca expurgado); dado pessoal no log;
        // FAILED apagando o anterior; anterior apagado antes de a conclusão dar certo, fora da transação
        DataExport anterior = pedir(ANA);
        servico.process();
        DataExport pronto = linhas.get(anterior.id()).export();
        DataExport deAna = pedir(ANA);
        DataExport deBia = pedir(BIA);
        switch (onde) {
            case "coleta" -> coletaQuebraPara = ANA;
            case "gravacao" -> gravacaoQuebraPara = ANA;
            default -> apagamentoQuebraPara = ANA;
        }

        servico.process();

        assertThat(linhas.get(anterior.id())).isEqualTo(new Linha(ANA, pronto));

        DataExport falho = linhas.get(deAna.id()).export();
        assertThat(falho.status()).isEqualTo(DataExportStatus.FAILED);
        assertThat(falho.data()).isNull();
        assertThat(falho.expiresAt()).isEqualTo(falho.completedAt().plus(SETE_DIAS));
        assertThat(linhas.get(deBia.id()).export().status()).isEqualTo(DataExportStatus.READY);
        assertThat(registros.list).isNotEmpty().allSatisfy(r -> {
            String tudo = r.getFormattedMessage()
                    + (r.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(r.getThrowableProxy()));
            assertThat(tudo).doesNotContain("test-marcador-do-export");
        });
        assertThat(registros.list).anySatisfy(r ->
                assertThat(r.getFormattedMessage()).contains(deAna.id().toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"coleta", "gravacao", "apagamento"})
    void deve_marcar_como_falho_o_que_estourou_com_error_e_seguir_a_fila(String onde) {
        // prova: «qualquer falha», também a que não é RuntimeException, vale para um só pedido · mata: catch só de
        // RuntimeException (a fila para no mais antigo e o expurgo não roda); engolir sem marcar FAILED; FAILED sem
        // prazo; anterior apagado; mensagem ou pilha no log
        UUID carla = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d");
        DataExport vencido = pedir(carla);
        servico.process();
        relogio.agora = INICIO.plus(Duration.ofDays(6));
        DataExport anterior = pedir(ANA);
        servico.process();
        DataExport pronto = linhas.get(anterior.id()).export();
        DataExport deAna = pedir(ANA);
        DataExport deBia = pedir(BIA);
        relogio.agora = INICIO.plus(SETE_DIAS).plus(Duration.ofHours(1));
        switch (onde) {
            case "coleta" -> coletaEstouraPara = ANA;
            case "gravacao" -> gravacaoEstouraPara = ANA;
            default -> apagamentoEstouraPara = ANA;
        }

        assertThatCode(servico::process).as("o Error de um pedido não sai do job").doesNotThrowAnyException();

        DataExport falho = linhas.get(deAna.id()).export();
        assertThat(falho.status()).isEqualTo(DataExportStatus.FAILED);
        assertThat(falho.data()).isNull();
        assertThat(falho.expiresAt()).isEqualTo(falho.completedAt().plus(SETE_DIAS));
        assertThat(linhas.get(anterior.id())).isEqualTo(new Linha(ANA, pronto));
        assertThat(linhas.get(deBia.id()).export().status()).isEqualTo(DataExportStatus.READY);
        assertThat(linhas).as("o expurgo rodou").doesNotContainKey(vencido.id());
        exigirLogSemDado(deAna.id());
    }

    @Test
    void deve_seguir_a_fila_quando_ate_a_marcacao_da_falha_estoura_com_error() {
        // prova: nem a marcação do FAILED para a fila; o pedido fica PENDING para a rodada seguinte · mata: captura da
        // marcação só de RuntimeException
        DataExport deAna = pedir(ANA);
        DataExport deBia = pedir(BIA);
        coletaQuebraPara = ANA;
        marcacaoEstouraPara = ANA;

        assertThatCode(servico::process).as("o Error da marcação não sai do job").doesNotThrowAnyException();

        assertThat(linhas.get(deAna.id()).export().status()).isEqualTo(DataExportStatus.PENDING);
        assertThat(linhas.get(deBia.id()).export().status()).isEqualTo(DataExportStatus.READY);
        exigirLogSemDado(deAna.id());
    }

    /** O log diz qual pedido falhou, sem mensagem nem pilha da exceção. */
    private void exigirLogSemDado(UUID id) {
        assertThat(registros.list).isNotEmpty().allSatisfy(r -> {
            assertThat(r.getFormattedMessage()).doesNotContain("test-marcador-do-export", "sem memoria");
            assertThat(r.getThrowableProxy()).isNull();
        });
        assertThat(registros.list).anySatisfy(r ->
                assertThat(r.getFormattedMessage()).contains(id.toString()));
    }

    @Test
    void deve_deixar_so_o_export_novo_quando_ele_fica_pronto() {
        // prova: no máximo uma cópia pronta por usuário · mata: exports convivendo; apagar no pedido em vez de na
        // conclusão; apagar o de outro usuário; poupar o FAILED antigo; apagar o que acabou de ficar pronto
        pedir(ANA);
        coletaQuebraPara = ANA;
        servico.process();
        coletaQuebraPara = null;
        DataExport deBia = pedir(BIA);
        servico.process();
        DataExport primeiro = pedir(ANA);
        servico.process();
        assertThat(linhas).as("o READY apaga o FAILED").containsOnlyKeys(deBia.id(), primeiro.id());

        DataExport segundo = pedir(ANA);
        assertThat(servico.find(ANA, primeiro.id()).data()).as("pedir não apaga").isEqualTo(DADOS);
        servico.process();

        assertThat(linhas).containsOnlyKeys(deBia.id(), segundo.id());
        assertThatThrownBy(() -> servico.find(ANA, primeiro.id())).isInstanceOf(RecursoNaoEncontradoException.class);
        assertThat(servico.find(ANA, segundo.id()).status()).isEqualTo(DataExportStatus.READY);
        assertThat(servico.find(BIA, deBia.id()).data()).isEqualTo(DADOS);
    }

    @Test
    void deve_concluir_e_apagar_os_anteriores_na_mesma_transacao() {
        // prova: nada fica apagado pela metade · mata: apagar fora de transação ou em transação própria
        pedir(ANA);
        escritas.clear();

        servico.process();

        assertThat(escritas).hasSize(2);
        String concluir = escritas.stream().filter(e -> e.startsWith("concluir ")).findFirst().orElseThrow();
        String apagar = escritas.stream().filter(e -> e.startsWith("apagarAnteriores ")).findFirst().orElseThrow();
        assertThat(concluir.split(" ")[1]).isNotEqualTo("0").isEqualTo(apagar.split(" ")[1]);
    }

    @Test
    void deve_responder_nao_encontrado_ao_de_outro_usuario_ao_desconhecido_e_ao_vencido() {
        // prova: os três são o mesmo 404; o instante do prazo já é vencido · mata: busca sem o dono; prazo inclusivo;
        // vencido servido até o expurgo passar
        DataExport pedido = pedir(ANA);
        servico.process();
        Instant prazo = linhas.get(pedido.id()).export().expiresAt();

        assertThatThrownBy(() -> servico.find(BIA, pedido.id())).isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.find(ANA, UUID.randomUUID()))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        relogio.agora = prazo.minusNanos(1000);
        assertThat(servico.find(ANA, pedido.id()).data()).isEqualTo(DADOS);
        relogio.agora = prazo;
        assertThatThrownBy(() -> servico.find(ANA, pedido.id())).isInstanceOf(RecursoNaoEncontradoException.class);
    }

    @Test
    void deve_apagar_os_vencidos_quando_o_job_roda_e_so_eles() {
        // prova: o export não fica no banco além do prazo · mata: nunca expurgar; expurgar o que ainda vale
        DataExport velho = pedir(ANA);
        servico.process();
        relogio.agora = INICIO.plus(Duration.ofDays(6));
        DataExport novo = pedir(BIA);
        servico.process();
        assertThat(linhas).containsKeys(velho.id(), novo.id());

        relogio.agora = INICIO.plus(SETE_DIAS).plus(Duration.ofHours(1));
        servico.process();

        assertThat(linhas).containsOnlyKeys(novo.id());
    }

    @Test
    void nao_deve_escrever_o_ip_nem_os_dados_no_toString() {
        // prova: um log descuidado não leva dado pessoal · mata: toString gerado do record
        DataExport e = new DataExport(ANA, DataExportStatus.READY, INICIO, INICIO, INICIO, DADOS);

        assertThat(e.toString()).doesNotContain("test-marcador-do-export").contains(ANA.toString());
        assertThat(new RequestDataExportCommand(ANA, CARIMBO, IP).toString()).doesNotContain(IP, CARIMBO);
    }
}
