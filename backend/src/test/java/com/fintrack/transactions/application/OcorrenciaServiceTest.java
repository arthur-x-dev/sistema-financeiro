package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.GASTO;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.TestClock;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** M-0056: a ocorrência entra pela mesma porta do lançamento manual. */
class OcorrenciaServiceTest {

    private static final Transaction.Occurrence OCORRENCIA = new Transaction.Occurrence(
            UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000f1"), LocalDate.parse("2026-01-10"));

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(new TestClock());

    private Transaction lancar(UUID categoria, Transaction.Occurrence ocorrencia) {
        return servico.create(new CreateTransaction.Command(ANA, MENOR, Money.of("30.00", "BRL"), Direction.DEBIT,
                Instant.parse("2026-01-10T15:00:00Z"), "test-descricao-reservada", "test-loja", categoria, null, false,
                List.of(), null, ocorrencia, null));
    }

    @Test
    void deve_gravar_a_ocorrencia_efetivada_com_a_origem_manual_e_mover_o_saldo() {
        // prova: mesma porta, mais a ocorrência · mata: ocorrência perdida no caminho; estado pendente; saldo parado
        Transaction t = lancar(null, OCORRENCIA);

        assertThat(t.occurrence()).isEqualTo(OCORRENCIA);
        assertThat(livro.linhas.get(t.id()).occurrence()).isEqualTo(OCORRENCIA);
        assertThat(t.status()).isEqualTo(Transaction.Status.POSTED);
        assertThat(t.origin()).isEqualTo(Transaction.Origin.MANUAL);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("70.00");
    }

    @Test
    void deve_dar_a_categoria_pelo_motor_quando_a_recorrencia_nao_tem_e_respeitar_a_dada() {
        // prova: categoria dada ou pelo motor · mata: ocorrência sem passar pelo motor; motor por cima da dada
        livro.sugestao = new Categorizer.Match(GASTO, UUID.randomUUID(), CategoryRule.Source.USER);
        assertThat(lancar(null, OCORRENCIA).categorySource()).isEqualTo(Transaction.CategorySource.RULE);
        livro.consultados.clear();

        assertThat(lancar(GASTO, OCORRENCIA).categorySource()).isEqualTo(Transaction.CategorySource.USER);
        assertThat(livro.consultados).isEmpty();
    }

    @Test
    void deve_registrar_a_ocorrencia_sem_ator_e_o_lancamento_da_pessoa_com_ela() {
        // prova: quem cria a ocorrência é o sistema · mata: ator na do job; ator perdido no manual
        lancar(null, OCORRENCIA);
        lancar(null, null);

        assertThat(livro.auditados).extracting(e -> e.ator()).containsExactly(null, ANA);
    }
}
