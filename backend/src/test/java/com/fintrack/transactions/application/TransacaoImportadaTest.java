package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.DO_SISTEMA;
import static com.fintrack.transactions.application.LivroDeTeste.GASTO;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0066: o que a pessoa pode fazer com a transação importada. */
@Tag("seguranca")
class TransacaoImportadaTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");
    private static final Instant ONTEM = Instant.parse("2026-03-03T15:00:00Z");

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private Transaction gravada(Transaction.Origin origem) {
        Transaction t = new Transaction(UUID.randomUUID(), MENOR, Money.of("30.00", "BRL"), Direction.DEBIT,
                Transaction.Status.POSTED, ONTEM, "Teste", "Teste Loja", GASTO, Transaction.CategorySource.NONE,
                origem, "test-nota", false, AGORA, 0, List.of(), null, null, null);
        livro.insert(ANA, t);
        livro.saldos.put(MENOR, livro.saldos.get(MENOR).subtract(t.amount().amount()));
        return t;
    }

    private static UpdateTransaction.Command edicao(Transaction t, String campo) {
        return new UpdateTransaction.Command(ANA, t.id(), 0, campo.equals("accountId") ? MENOR : null,
                campo.equals("amount") ? t.amount() : null, campo.equals("direction") ? t.direction() : null,
                campo.equals("bookedAt") ? t.bookedAt() : null,
                campo.equals("description") ? t.description() : null,
                campo.equals("merchantName") ? t.merchantName() : null,
                campo.equals("categoryId") ? GASTO : null, campo.equals("notes") ? "test-outra" : null,
                campo.equals("international") ? false : null,
                campo.startsWith("sem-") ? Set.of(campo.substring(4)) : Set.of(),
                campo.equals("tags") ? List.of("viagem") : null, "203.0.113.7");
    }

    @ParameterizedTest
    @ValueSource(strings = {"accountId", "amount", "direction", "bookedAt", "description", "merchantName",
        "categoryId", "international", "sem-merchantName", "sem-categoryId"})
    void deve_recusar_com_409_qualquer_campo_do_banco_mesmo_igual(String campo) {
        // prova: importada só muda nota e tags · mata: regra só para a perna; campo igual aceito; limpar aceito
        for (Transaction.Origin origem : List.of(Transaction.Origin.AGGREGATOR, Transaction.Origin.OFX,
                Transaction.Origin.CSV)) {
            Transaction t = gravada(origem);

            assertThatThrownBy(() -> servico.update(edicao(t, campo))).isInstanceOf(ConflitoException.class);

            assertThat(livro.linhas.get(t.id()).version()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"notes", "tags", "sem-notes"})
    void deve_aceitar_nota_e_tags_na_importada(String campo) {
        // prova: o que é da pessoa · mata: importada imutável
        Transaction t = gravada(Transaction.Origin.AGGREGATOR);

        assertThat(servico.update(edicao(t, campo)).version()).isEqualTo(1);
    }

    @Test
    void deve_continuar_editando_a_manual_por_inteiro() {
        // prova: a regra não vaza para a manual · mata: 409 em toda edição
        Transaction t = gravada(Transaction.Origin.MANUAL);

        assertThat(servico.update(edicao(t, "description")).version()).isEqualTo(1);
    }

    private Transaction categorizar(Transaction t, UUID categoria) {
        return servico.categorize(new CategorizeTransaction.Command(ANA, t.id(), t.version(), categoria,
                "203.0.113.7"));
    }

    @Test
    void deve_aceitar_transferencia_na_importada_sem_aprender_regra() {
        // prova: a pessoa marca a transferência entre contas pela categoria (Fase 3, «Decidido aqui») · mata: o 400 de
        // hoje; regra aprendida que nunca se aplica; saldo mexido
        Transaction t = gravada(Transaction.Origin.AGGREGATOR);

        Transaction depois = categorizar(t, DO_SISTEMA);

        assertThat(depois.categoryId()).isEqualTo(DO_SISTEMA);
        assertThat(depois.categorySource()).isEqualTo(Transaction.CategorySource.USER);
        assertThat(depois.transferGroupId()).isNull();
        assertThat(livro.ensinados).isEmpty();
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("70.00");
        assertThat(categorizar(depois, GASTO).categoryId()).isEqualTo(GASTO);
    }

    @Test
    void deve_continuar_recusando_transferencia_na_manual() {
        // prova: a manual usa POST /transfers · mata: «Transferência» aceita em qualquer origem
        Transaction t = gravada(Transaction.Origin.MANUAL);

        assertThatThrownBy(() -> categorizar(t, DO_SISTEMA)).isInstanceOf(CampoInvalidoException.class);
    }

    @ParameterizedTest
    @EnumSource(value = Transaction.Origin.class, names = {"AGGREGATOR", "OFX", "CSV"})
    void deve_apagar_a_importada_e_devolver_o_saldo(Transaction.Origin origem) {
        // prova: o DELETE de sempre · mata: 409 na importada
        Transaction t = gravada(origem);

        servico.delete(ANA, t.id(), "203.0.113.7");

        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("100.00");
        assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo("100.00");
    }
}
