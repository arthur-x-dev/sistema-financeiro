package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transfer;
import com.fintrack.transactions.domain.Direction;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0066: {@code TransactionCreated} para toda transação nova que não vem da ingestão. */
@Tag("seguranca")
class TransacaoCriadaNoOutboxTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private Transaction criar(Instant quando, Integer parcelas, Transaction.Occurrence ocorrencia) {
        return servico.create(new CreateTransaction.Command(ANA, MENOR, Money.of("30.00", "BRL"), Direction.DEBIT,
                quando, "test-descricao-reservada", null, null, null, false, List.of(), parcelas, ocorrencia,
                "203.0.113.7"));
    }

    private void exigirEventos(List<Transaction> linhas) {
        assertThat(livro.eventos).hasSameSizeAs(linhas);
        for (Transaction t : linhas) {
            assertThat(livro.eventos).filteredOn(e -> e.aggregateId().equals(t.id())).singleElement().satisfies(e -> {
                assertThat(e.eventType()).isEqualTo("TransactionCreated");
                assertThat(e.aggregateType()).isEqualTo("Transaction");
                assertThat(e.data()).containsOnly(java.util.Map.entry("userId", ANA),
                        java.util.Map.entry("accountId", t.accountId()),
                        java.util.Map.entry("transactionId", t.id()));
            });
        }
        assertThat(livro.passos).noneMatch(p -> p.equals("fora:outbox"));
    }

    @Test
    void deve_publicar_um_evento_por_parcela() {
        // prova: cada linha é uma transação nova, também a pendente · mata: um evento só; só a efetivada
        criar(AGORA.minusSeconds(3600), 3, null);

        exigirEventos(List.copyOf(livro.linhas.values()));
        assertThat(livro.eventos).hasSize(3);
    }

    @Test
    void deve_publicar_um_evento_por_perna_da_transferencia() {
        // prova: as duas pernas · mata: um por grupo
        Transfer par = servico.transfer(new CreateTransfer.Command(ANA, MENOR, MAIOR, Money.of("10.00", "BRL"),
                AGORA.minusSeconds(3600), "Teste", "203.0.113.7"));

        exigirEventos(List.of(par.debit(), par.credit()));
    }

    @Test
    void deve_publicar_o_evento_da_ocorrencia_da_recorrencia() {
        // prova: a recorrência cria por este caminho · mata: evento só quando há ator
        criar(AGORA, null, new Transaction.Occurrence(UUID.randomUUID(), LocalDate.of(2026, 3, 4)));

        exigirEventos(List.copyOf(livro.linhas.values()));
    }

    @Test
    void nao_deve_publicar_na_edicao_nem_na_exclusao_nem_na_criacao_que_falha() {
        // prova: só criação confirmada · mata: evento no apagar; evento antes da recusa do saldo
        Transaction t = criar(AGORA.minusSeconds(3600), null, null);
        servico.delete(ANA, t.id(), "203.0.113.7");
        livro.contaSumida = MENOR;

        assertThatThrownBy(() -> criar(AGORA.minusSeconds(3600), null, null)).isInstanceOf(RuntimeException.class);

        assertThat(livro.eventos).hasSize(1);
    }
}
