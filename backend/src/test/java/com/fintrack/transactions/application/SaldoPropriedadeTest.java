package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;
import org.junit.jupiter.api.Tag;

/** M-0049, 4.5 regra 4: o saldo é a abertura mais os créditos menos os débitos das vivas, depois de cada operação. */
@Tag("propriedade")
class SaldoPropriedadeTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");

    /**
     * {@code tipo} 0 lança, 1 edita, 2 apaga, 3 transfere (M-0054); {@code alvo} escolhe qual das vivas. Nulos na
     * edição: não mexe.
     */
    record Passo(int tipo, int alvo, UUID conta, Long centavos, Direction direcao) {
    }

    @Provide
    Arbitrary<List<Passo>> passos() {
        return passos(Arbitraries.integers().between(0, 3));
    }

    /** M-0054: só o que mexe em transferência; a edição de uma perna é sempre recusada. */
    @Provide
    Arbitrary<List<Passo>> soTransferencias() {
        return passos(Arbitraries.of(1, 2, 3, 3));
    }

    private static Arbitrary<List<Passo>> passos(Arbitrary<Integer> tipos) {
        return Combinators.combine(
                tipos,
                Arbitraries.integers().between(0, 100),
                Arbitraries.of(MENOR, MAIOR).injectNull(0.3),
                Arbitraries.longs().between(1, 100_000).injectNull(0.3),
                Arbitraries.of(Direction.class).injectNull(0.3))
                .as(Passo::new).list().ofMinSize(1).ofMaxSize(25);
    }

    @Property
    void deve_manter_o_saldo_igual_a_soma_das_vivas(@ForAll("passos") @Size(min = 1) List<Passo> passos) {
        // prova: a invariante em sequências geradas · mata: desfazer com o sinal errado; esquecer a conta antiga;
        // apagar sem desfazer; efeito aplicado duas vezes
        LivroDeTeste livro = new LivroDeTeste();
        TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

        for (Passo p : passos) {
            List<Transaction> vivas = List.copyOf(livro.linhas.values());
            if (p.tipo() == 3) {
                transferir(servico, p);
            } else if (p.tipo() == 0 || vivas.isEmpty()) {
                servico.create(new CreateTransaction.Command(ANA, p.conta() == null ? MENOR : p.conta(),
                        reais(p.centavos() == null ? 1 : p.centavos()),
                        p.direcao() == null ? Direction.DEBIT : p.direcao(), AGORA.minusSeconds(3600), "Teste", null,
                        null, null, false, List.of(), null, null, "203.0.113.7"));
            } else if (p.tipo() == 1) {
                Transaction t = vivas.get(p.alvo() % vivas.size());
                editar(servico, t, p);
            } else {
                servico.delete(ANA, vivas.get(p.alvo() % vivas.size()).id(), "203.0.113.7");
            }
            assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(livro.esperado(MENOR));
            assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo(livro.esperado(MAIOR));
            pernasAosPares(livro);
        }
    }

    @Property
    void deve_manter_a_soma_das_duas_contas_em_qualquer_sequencia_de_transferencias(
            @ForAll("soTransferencias") @Size(min = 1) List<Passo> passos) {
        // prova (M-0054): transferir, apagar uma perna e tentar editá-la não criam nem somem com dinheiro · mata: as
        // duas pernas com o mesmo sentido; uma perna sem o movimento; apagar só a perna pedida; edição de valor, conta
        // ou sentido de uma perna aceita
        LivroDeTeste livro = new LivroDeTeste();
        TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

        for (Passo p : passos) {
            List<Transaction> vivas = List.copyOf(livro.linhas.values());
            if (p.tipo() == 3) {
                transferir(servico, p);
            } else if (!vivas.isEmpty() && p.tipo() == 1) {
                editar(servico, vivas.get(p.alvo() % vivas.size()), p);
            } else if (!vivas.isEmpty()) {
                servico.delete(ANA, vivas.get(p.alvo() % vivas.size()).id(), "203.0.113.7");
            }
            assertThat(livro.saldos.get(MENOR).add(livro.saldos.get(MAIOR))).isEqualByComparingTo("200.00");
            assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(livro.esperado(MENOR));
            pernasAosPares(livro);
        }
    }

    private static void transferir(TransactionService servico, Passo p) {
        UUID de = p.conta() == null ? MENOR : p.conta();
        servico.transfer(new CreateTransfer.Command(ANA, de, de.equals(MENOR) ? MAIOR : MENOR,
                reais(p.centavos() == null ? 1 : p.centavos()), AGORA.minusSeconds(3600), "Teste", "203.0.113.7"));
    }

    /** A perna de uma transferência recusa a edição que não é de nota ou de tag. */
    private static void editar(TransactionService servico, Transaction t, Passo p) {
        UpdateTransaction.Command edicao = new UpdateTransaction.Command(ANA, t.id(), t.version(), p.conta(),
                p.centavos() == null ? null : reais(p.centavos()), p.direcao(), null, "Teste Editada", null, null,
                null, null, Set.of(), null, "203.0.113.7");
        if (t.transferGroupId() == null) {
            servico.update(edicao);
        } else {
            assertThatThrownBy(() -> servico.update(edicao)).isInstanceOf(ConflitoException.class);
        }
    }

    /** Uma transferência viva tem as duas pernas, e uma apagada não tem nenhuma. */
    private static void pernasAosPares(LivroDeTeste livro) {
        assertThat(livro.linhas.values().stream().filter(t -> t.transferGroupId() != null)
                .collect(Collectors.groupingBy(Transaction::transferGroupId, Collectors.counting())).values())
                .allMatch(n -> n == 2);
    }

    private static Money reais(long centavos) {
        return new Money(BigDecimal.valueOf(centavos, 2), new CurrencyCode("BRL"));
    }
}
