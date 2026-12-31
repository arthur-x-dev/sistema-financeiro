package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeIngestao.ANA;
import static com.fintrack.transactions.application.LivroDeIngestao.CONEXAO;
import static com.fintrack.transactions.application.LivroDeIngestao.MAIOR;
import static com.fintrack.transactions.application.LivroDeIngestao.MENOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.IngestTransactions.Item;
import com.fintrack.transactions.application.port.in.Transaction.Origin;
import com.fintrack.transactions.application.port.in.Transaction.Status;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Tag;

/** M-0066: qualquer ordem e repetição de lotes dá o mesmo resultado, e o saldo fecha. */
@Tag("propriedade")
class IngestaoPropriedadeTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");

    /** A versão pendente ({@code efetivada = false}) ou a efetivada da transação {@code numero}. */
    record Versao(int numero, boolean efetivada) {

        /** Cada número tem uma pendente e uma efetivada fixas, de valores diferentes. */
        Item item() {
            long centavos = 100L * (numero + 1) + (efetivada ? 7 : 0);
            return new Item("test-" + numero, numero % 2 == 0 ? MENOR : MAIOR,
                    new Money(BigDecimal.valueOf(centavos, 2),
                            new com.fintrack.shared.money.CurrencyCode("BRL")),
                    numero % 3 == 0 ? IngestTransactions.Direction.CREDIT : IngestTransactions.Direction.DEBIT,
                    efetivada ? Status.POSTED : Status.PENDING, AGORA.minusSeconds(3600), "Teste " + numero, null);
        }
    }

    @Provide
    Arbitrary<List<List<Versao>>> lotes() {
        return Combinators.combine(Arbitraries.integers().between(0, 5), Arbitraries.of(true, false))
                .as(Versao::new).list().ofMinSize(1).ofMaxSize(8).list().ofMinSize(1).ofMaxSize(6);
    }

    @Property
    void deve_chegar_ao_mesmo_estado_em_qualquer_ordem_e_repeticao(@ForAll("lotes") List<List<Versao>> lotes) {
        // prova: o resultado depende só do que chegou · mata: efetivada que regride; repetição que soma; linha nova
        // na efetivação; saldo pelo valor inteiro na atualização
        LivroDeIngestao livro = new LivroDeIngestao();
        IngestionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));
        Map<Integer, Boolean> chegou = new LinkedHashMap<>();
        int criadas = 0;

        for (List<Versao> lote : lotes) {
            criadas += servico.ingest(new IngestTransactions.Batch(ANA, CONEXAO, Origin.AGGREGATOR,
                    lote.stream().map(Versao::item).toList())).created();
            // dentro do lote a última versão vale, mas a pendente não desfaz a efetivada de um lote anterior
            Map<Integer, Boolean> doLote = new LinkedHashMap<>();
            lote.forEach(v -> doLote.put(v.numero(), v.efetivada()));
            doLote.forEach((numero, efetivada) -> chegou.merge(numero, efetivada, Boolean::logicalOr));

            assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(livro.esperado(MENOR));
            assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo(livro.esperado(MAIOR));
        }

        assertThat(livro.linhas).hasSameSizeAs(chegou.keySet());
        assertThat(criadas).isEqualTo(chegou.size());
        assertThat(livro.eventos).hasSize(chegou.size());
        chegou.forEach((numero, efetivada) -> {
            Item esperado = new Versao(numero, efetivada).item();
            assertThat(livro.unica("test-" + numero).transaction().amount()).isEqualTo(esperado.amount());
            assertThat(livro.unica("test-" + numero).transaction().status()).isEqualTo(esperado.status());
        });
    }
}
