package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.CreateTransaction;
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

    /** {@code tipo} 0 lança, 1 edita, 2 apaga; {@code alvo} escolhe qual das vivas. Nulos na edição: não mexe. */
    record Passo(int tipo, int alvo, UUID conta, Long centavos, Direction direcao) {
    }

    @Provide
    Arbitrary<List<Passo>> passos() {
        return Combinators.combine(
                Arbitraries.integers().between(0, 2),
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
            if (p.tipo() == 0 || vivas.isEmpty()) {
                servico.create(new CreateTransaction.Command(ANA, p.conta() == null ? MENOR : p.conta(),
                        reais(p.centavos() == null ? 1 : p.centavos()),
                        p.direcao() == null ? Direction.DEBIT : p.direcao(), AGORA.minusSeconds(3600), "Teste", null,
                        null, null, false, List.of(), "203.0.113.7"));
            } else if (p.tipo() == 1) {
                Transaction t = vivas.get(p.alvo() % vivas.size());
                servico.update(new UpdateTransaction.Command(ANA, t.id(), t.version(), p.conta(),
                        p.centavos() == null ? null : reais(p.centavos()), p.direcao(), null, "Teste Editada", null,
                        null, null, null, Set.of(), null, "203.0.113.7"));
            } else {
                servico.delete(ANA, vivas.get(p.alvo() % vivas.size()).id(), "203.0.113.7");
            }
            assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(livro.esperado(MENOR));
            assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo(livro.esperado(MAIOR));
        }
    }

    private static Money reais(long centavos) {
        return new Money(BigDecimal.valueOf(centavos, 2), new CurrencyCode("BRL"));
    }
}
