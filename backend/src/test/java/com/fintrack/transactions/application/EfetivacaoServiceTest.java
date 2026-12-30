package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ABERTURA;
import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.BIA;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.TestClock;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transaction.Status;
import com.fintrack.transactions.domain.Direction;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

/** M-0055: a efetivação do que venceu. O relógio começa em 2026-01-15T12:00Z, 09h em São Paulo. */
@Tag("seguranca")
class EfetivacaoServiceTest {

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TestClock relogio = new TestClock();
    private final TransactionService servico = livro.servico(relogio);

    private Transaction criar(UUID dono, UUID conta, String valor, Instant quando, Integer parcelas) {
        return servico.create(new CreateTransaction.Command(dono, conta, Money.of(valor, "BRL"), Direction.DEBIT,
                quando, "test-descricao-reservada", null, null, null, false, List.of(), parcelas, null, "203.0.113.7"));
    }

    private Transaction criar(UUID conta, String valor, String quando) {
        return criar(ANA, conta, valor, Instant.parse(quando), null);
    }

    private Status estado(Transaction t) {
        return livro.linhas.get(t.id()).status();
    }

    private void passar(int dias) {
        relogio.avancar(Duration.ofDays(dias));
    }

    @Test
    void deve_efetivar_uma_parcela_por_mes() {
        // prova: o «Pronto quando» da fase · mata: efetivar tudo que é pendente; não somar; somar duas vezes
        criar(ANA, MENOR, "30.00", TestClock.INICIO, 3);

        assertThat(servico.postDue()).isZero();
        passar(31);
        assertThat(servico.postDue()).isEqualTo(1);

        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("80.00");
        assertThat(servico.postDue()).isZero();
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("80.00");
    }

    @Test
    void deve_subir_a_versao_e_registrar_a_efetivacao_sem_ator_valor_nem_texto() {
        // prova: G7 · mata: versão parada (o PATCH com a ETag velha moveria o saldo de novo); ação trocada; ator
        // inventado; valor ou texto nos detalhes; trilha fora da transação do item
        Transaction t = criar(MENOR, "12.34", "2026-01-20T12:00:00Z");
        livro.auditados.clear();
        livro.passos.clear();
        passar(10);

        servico.postDue();

        assertThat(livro.linhas.get(t.id()).version()).isEqualTo(1);
        assertThat(livro.auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("TRANSACTION_POSTED");
            assertThat(e.tipoDaEntidade()).isEqualTo("transaction");
            assertThat(e.idDaEntidade()).isEqualTo(t.id());
            assertThat(e.ator()).isNull();
            assertThat(e.ip()).isNull();
            assertThat(String.valueOf(e.detalhes())).doesNotContain("12.34", "test-descricao");
        });
        assertThat(livro.passos).containsExactly("linha", "saldo:" + MENOR, "trilha");
    }

    @ParameterizedTest
    @CsvSource({
        "America/Sao_Paulo, 2026-01-21T02:59:59Z, POSTED", "America/Sao_Paulo, 2026-01-21T03:00:00Z, PENDING",
        "Asia/Tokyo, 2026-01-20T14:59:59Z, POSTED", "Asia/Tokyo, 2026-01-20T15:00:00Z, PENDING",
        "Pacific/Pago_Pago, 2026-01-21T10:59:59Z, POSTED", "Pacific/Pago_Pago, 2026-01-21T11:00:00Z, PENDING",
        "Pacific/Kiritimati, 2026-01-21T09:59:59Z, POSTED", "Pacific/Kiritimati, 2026-01-21T10:00:00Z, PENDING"})
    void deve_efetivar_o_dia_de_hoje_no_fuso_de_agora_mesmo_antes_da_hora(String fuso, Instant quando,
            Status depois) {
        // prova: D8 e D5, o fuso do perfil na hora do job · mata: `booked_at <= agora`; dia em UTC; fuso fixo
        Transaction t = criar(ANA, MENOR, "1.00", quando, null);
        livro.fuso = fuso;
        // o job roda às 08h locais do dia da última hora aceita em cada borda: 20/01, ou 21/01 em Kiritimati
        Instant oito = java.time.LocalDate.of(2026, 1, fuso.equals("Pacific/Kiritimati") ? 21 : 20).atTime(8, 0)
                .atZone(java.time.ZoneId.of(fuso)).toInstant();
        relogio.avancar(Duration.between(relogio.instant(), oito));

        servico.postDue();

        assertThat(estado(t)).isEqualTo(depois);
    }

    @Test
    void deve_decidir_pelo_fuso_de_cada_dono() {
        // prova: o job atravessa as pessoas · mata: fuso da primeira para todas
        Instant quando = Instant.parse("2026-01-21T06:00:00Z");
        Transaction daAna = criar(ANA, MENOR, "1.00", quando, null);
        Transaction daBia = criar(BIA, MAIOR, "1.00", quando, null);
        livro.fusos.put(BIA, "Pacific/Kiritimati");
        passar(5);

        assertThat(servico.postDue()).isEqualTo(1);

        assertThat(estado(daAna)).isEqualTo(Status.PENDING);
        assertThat(estado(daBia)).isEqualTo(Status.POSTED);
    }

    @Test
    void nao_deve_efetivar_de_quem_nao_esta_ativo() {
        // prova: conta em exclusão não anda, e a dos outros sim · mata: sem consultar o perfil; parar no primeiro
        // inativo; NaoAutenticadoException derrubando o job
        Transaction daBia = criar(BIA, MAIOR, "1.00", Instant.parse("2026-01-20T12:00:00Z"), null);
        Transaction daAna = criar(MENOR, "1.00", "2026-01-21T12:00:00Z");
        livro.inativos.add(BIA);
        passar(10);

        assertThat(servico.postDue()).isEqualTo(1);

        assertThat(estado(daBia)).isEqualTo(Status.PENDING);
        assertThat(estado(daAna)).isEqualTo(Status.POSTED);
        assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo(ABERTURA);
        livro.inativos.clear();
        assertThat(servico.postDue()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void deve_seguir_depois_da_que_falha_e_avisar_no_log_sem_dado_da_pessoa(boolean contaSumida) {
        // prova: uma transação por item; a falha aparece a cada rodada · mata: uma transação só para todas; exceção que
        // interrompe o laço; falha engolida sem log; descrição ou valor no log; linha efetivada sem saldo
        Transaction ruim = criar(MAIOR, "12.34", "2026-01-20T12:00:00Z");
        Transaction boa = criar(MENOR, "1.00", "2026-01-21T12:00:00Z");
        if (contaSumida) {
            livro.contaSumida = MAIOR;
        } else {
            livro.contaEstourada = MAIOR;
        }
        livro.transacoesAbertas = 0;
        passar(10);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        Logger raiz = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        raiz.addAppender(log);
        try {
            assertThat(servico.postDue()).isEqualTo(1);
            assertThat(servico.postDue()).isZero();
        } finally {
            raiz.detachAppender(log);
        }

        assertThat(estado(boa)).isEqualTo(Status.POSTED);
        assertThat(livro.linhas.get(ruim.id())).isEqualTo(ruim);
        assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo(ABERTURA);
        assertThat(livro.transacoesAbertas).isGreaterThanOrEqualTo(3);
        assertThat(log.list).filteredOn(e -> e.getLevel().isGreaterOrEqual(ch.qos.logback.classic.Level.WARN)
                && e.getFormattedMessage().contains(ruim.id().toString())).hasSize(2);
        assertThat(log.list.stream().map(e -> e.getFormattedMessage()
                + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy())))
                .collect(Collectors.joining("\n"))).doesNotContain("test-descricao-reservada", "12.34");
    }

    @Test
    void deve_seguir_depois_de_um_Error_num_item() {
        // prova: fase 2, 4.2, «falha de um não trava a fila» (o Error da M-0014) · mata: capturar só RuntimeException
        // no item (o mesmo item para a fila em toda rodada, e as de trás nunca são efetivadas)
        Transaction ruim = criar(MAIOR, "1.00", "2026-01-20T12:00:00Z");
        Transaction boa = criar(MENOR, "1.00", "2026-01-21T12:00:00Z");
        livro.contaEstourada = MAIOR;
        livro.falhaDaConta = () -> {
            throw new StackOverflowError("test-erro");
        };
        passar(10);

        assertThat(servico.postDue()).isEqualTo(1);

        assertThat(estado(boa)).isEqualTo(Status.POSTED);
        assertThat(livro.linhas.get(ruim.id())).isEqualTo(ruim);
    }

    @Test
    void nao_deve_levar_a_mensagem_da_falha_ao_log() {
        // prova: a mensagem do banco traz valor e texto · mata: a exceção ou a mensagem dela no WARN
        criar(MAIOR, "1.00", "2026-01-20T12:00:00Z");
        livro.contaEstourada = MAIOR;
        livro.falhaDaConta = () -> {
            throw new IllegalStateException("test-mensagem-do-banco");
        };
        passar(10);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        Logger raiz = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        raiz.addAppender(log);
        try {
            servico.postDue();
        } finally {
            raiz.detachAppender(log);
        }

        assertThat(log.list).isNotEmpty().allSatisfy(e -> {
            assertThat(e.getFormattedMessage()).doesNotContain("test-mensagem-do-banco");
            assertThat(e.getThrowableProxy()).isNull();
        });
    }

    @Test
    void deve_mover_o_saldo_pelo_que_a_linha_diz_na_hora_de_efetivar() {
        // prova: a edição que chega entre a lista e a efetivação vale · mata: saldo pela linha lida antes do update
        Transaction t = criar(MENOR, "30.00", "2026-01-20T12:00:00Z");
        passar(10);
        livro.antesDeEfetivar = id -> {
            Transaction a = livro.linhas.get(id);
            livro.linhas.put(id, new Transaction(a.id(), a.accountId(), Money.of("50.00", "BRL"), a.direction(),
                    a.status(), a.bookedAt(), a.description(), a.merchantName(), a.categoryId(), a.categorySource(),
                    a.origin(), a.notes(), a.international(), a.createdAt(), 1, a.tags(), null, null, null));
        };

        assertThat(servico.postDue()).isEqualTo(1);

        assertThat(estado(t)).isEqualTo(Status.POSTED);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("50.00");
    }

    @Test
    void deve_pegar_em_lotes_e_passar_das_que_falham() {
        // prova: lote com limite e retomada pela posição · mata: sem limite; um lote só por rodada; repetir o primeiro
        // lote (as que falham travam as de trás para sempre)
        for (int i = 0; i < 220; i++) {
            criar(ANA, MAIOR, "0.01", Instant.parse("2026-01-20T12:00:00Z"), null);
        }
        for (int i = 0; i < 30; i++) {
            criar(MENOR, "0.01", "2026-01-21T12:00:00Z");
        }
        livro.contaEstourada = MAIOR;
        passar(10);

        assertThat(servico.postDue()).isEqualTo(30);

        assertThat(livro.limites).hasSizeGreaterThan(1).allSatisfy(n -> assertThat(n).isBetween(2, 100));
        livro.contaEstourada = null;
        assertThat(servico.postDue()).isEqualTo(220);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void nao_deve_mover_o_saldo_da_que_saiu_entre_a_lista_e_a_efetivacao(boolean apagada) {
        // prova: a efetivação é condicional · mata: mover o saldo pelo que a lista viu; efetivar a apagada ou a adiada
        Transaction t = criar(MENOR, "30.00", "2026-01-20T12:00:00Z");
        passar(10);
        livro.antesDeEfetivar = id -> {
            if (apagada) {
                livro.linhas.remove(id);
            } else {
                Transaction a = livro.linhas.get(id);
                livro.linhas.put(id, new Transaction(a.id(), a.accountId(), a.amount(), a.direction(), a.status(),
                        Instant.parse("2027-01-01T12:00:00Z"), a.description(), a.merchantName(), a.categoryId(),
                        a.categorySource(), a.origin(), a.notes(), a.international(), a.createdAt(), 1, a.tags(),
                        null, null, null));
            }
        };
        livro.auditados.clear();

        assertThat(servico.postDue()).isZero();

        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(ABERTURA);
        assertThat(livro.auditados).isEmpty();
        assertThat(livro.linhas.values()).noneMatch(a -> a.status() == Status.POSTED && a.id().equals(t.id()));
    }
}
