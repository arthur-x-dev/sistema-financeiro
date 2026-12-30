package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ABERTURA;
import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.GASTO;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static com.fintrack.transactions.application.LivroDeTeste.RECEITA;
import static com.fintrack.transactions.application.LivroDeTeste.TRANSFERENCIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.util.List;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0052: a categoria que o lançamento recebe e a correção que ensina, com as portas em memória. */
@Tag("seguranca")
class CategorizacaoServiceTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");
    private static final String IP = "203.0.113.7";

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private Transaction lancado(Direction direcao, UUID categoria, String estabelecimento) {
        return servico.create(new CreateTransaction.Command(ANA, MENOR, Money.of("10.00", "BRL"), direcao,
                AGORA.minusSeconds(3600), "Teste Compra", estabelecimento, categoria,
                        null, false, List.of(), null, null, IP));
    }

    private Transaction corrigir(Transaction t, UUID categoria) {
        return servico.categorize(new CategorizeTransaction.Command(ANA, t.id(), t.version(), categoria, IP));
    }

    private static void recusaNoCampo(Runnable acao, String campo) {
        assertThatThrownBy(acao::run).isInstanceOfSatisfying(CampoInvalidoException.class,
                e -> assertThat(e.campo()).isEqualTo(campo));
    }

    // ---- na criação ---------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"USER, RULE", "LEARNED, LEARNED"})
    void deve_dar_a_categoria_da_regra_dizendo_de_onde_ela_veio(CategoryRule.Source daRegra,
            Transaction.CategorySource esperada) {
        // prova: o comportamento da fase · mata: motor não chamado; categorySource USER ou NONE; RULE e LEARNED
        // trocados
        livro.sugestao = new Categorizer.Match(GASTO, UUID.randomUUID(), daRegra);

        Transaction criada = lancado(Direction.DEBIT, null, "Teste Loja");

        assertThat(criada.categoryId()).isEqualTo(GASTO);
        assertThat(criada.categorySource()).isEqualTo(esperada);
        assertThat(livro.linhas.get(criada.id())).isEqualTo(criada);
        assertThat(livro.consultados).containsExactly(new Categorizer.Text(ANA, "Teste Loja", "Teste Compra"));
        assertThat(livro.ensinados).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"DEBIT, EXPENSE", "CREDIT, INCOME"})
    void deve_pedir_ao_motor_o_tipo_de_categoria_da_direcao(Direction direcao, Category.Kind tipo) {
        // prova: débito é gasto e crédito é receita · mata: tipos trocados; tipo fixo
        lancado(direcao, null, null);

        assertThat(livro.tiposPedidos).containsExactly(tipo);
    }

    @Test
    void deve_consultar_o_motor_dentro_da_transacao_e_antes_da_linha_e_do_saldo() {
        // prova: a categoria que o motor segura vale até o commit, e vem primeiro na ordem de trava · mata: consulta
        // fora da transação; depois do insert ou do saldo
        lancado(Direction.DEBIT, null, null);

        assertThat(livro.passos).containsSubsequence("motor", "linha", "saldo:" + MENOR).contains("motor");
    }

    @Test
    void deve_ficar_sem_categoria_quando_nenhuma_regra_serve() {
        // prova: NONE · mata: RULE sem categoria; NullPointerException na resposta vazia
        Transaction criada = lancado(Direction.DEBIT, null, null);

        assertThat(criada.categoryId()).isNull();
        assertThat(criada.categorySource()).isEqualTo(Transaction.CategorySource.NONE);
    }

    @Test
    void nao_deve_consultar_regra_nem_ensinar_quando_a_categoria_vem_no_pedido() {
        // prova: a enviada é USER e não ensina · mata: a regra por cima da escolha; aprendizado na criação
        livro.sugestao = new Categorizer.Match(RECEITA, UUID.randomUUID(), CategoryRule.Source.USER);

        Transaction criada = lancado(Direction.DEBIT, GASTO, "Teste Loja");

        assertThat(criada.categoryId()).isEqualTo(GASTO);
        assertThat(criada.categorySource()).isEqualTo(Transaction.CategorySource.USER);
        assertThat(livro.consultados).isEmpty();
        assertThat(livro.ensinados).isEmpty();
    }

    @Test
    void nao_deve_consultar_regra_nem_ensinar_na_edicao() {
        // prova: só o PUT ensina, e o PATCH não recategoriza · mata: aprendizado no PATCH; motor chamado na edição
        Transaction criada = lancado(Direction.DEBIT, null, "Teste Loja");
        livro.consultados.clear();

        servico.update(new UpdateTransaction.Command(ANA, criada.id(), 0, null, null, null, null, "Teste Outra", null,
                GASTO, null, null, Set.of(), null, IP));

        assertThat(livro.consultados).isEmpty();
        assertThat(livro.ensinados).isEmpty();
    }

    // ---- a correção ---------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_gravar_como_escolha_da_pessoa_e_ensinar_o_texto_da_transacao(boolean comEstabelecimento) {
        // prova: USER, versão nova, saldo parado e o que se ensina · mata: categorySource mantido; saldo movido;
        // campo da transação perdido; textos trocados no aprendizado; aprendizado fora da transação
        livro.sugestao = new Categorizer.Match(GASTO, UUID.randomUUID(), CategoryRule.Source.LEARNED);
        String estabelecimento = comEstabelecimento ? "Teste Loja" : null;
        Transaction criada = lancado(Direction.DEBIT, null, estabelecimento);
        livro.passos.clear();

        Transaction corrigida = corrigir(criada, GASTO);

        assertThat(corrigida).isEqualTo(new Transaction(criada.id(), criada.accountId(), criada.amount(),
                criada.direction(), criada.status(), criada.bookedAt(), criada.description(), estabelecimento, GASTO,
                Transaction.CategorySource.USER, criada.origin(), null, false, criada.createdAt(), 1, List.of(),
                null, null, null));
        assertThat(livro.ensinados).containsExactly(
                new LearnCategory.Command(ANA, estabelecimento, "Teste Compra", GASTO, IP));
        assertThat(livro.passos).containsSubsequence("categoria", "linha", "regra")
                .noneMatch(p -> p.startsWith("saldo") || p.startsWith("fora:") && !p.equals("fora:trilha"));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(ABERTURA.subtract(new java.math.BigDecimal("10.00")));
    }

    @Test
    void deve_auditar_a_correcao_como_edicao_da_categoria_sem_texto() {
        // prova: a trilha · mata: sem registro; texto nos detalhes; outro campo
        Transaction criada = lancado(Direction.DEBIT, null, "Teste Loja");

        corrigir(criada, GASTO);

        assertThat(livro.auditados).hasSize(2).last().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("TRANSACTION_UPDATED");
            assertThat(e.idDaEntidade()).isEqualTo(criada.id());
            assertThat(e.ip()).isEqualTo(IP);
            assertThat(e.detalhes()).isEqualTo(java.util.Map.of("fields", java.util.List.of("categoryId")));
        });
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "DEBIT, RECEITA", "CREDIT, GASTO", "DEBIT, TRANSFERENCIA", "CREDIT, TRANSFERENCIA", "DEBIT, OUTRA"})
    void deve_recusar_a_categoria_que_nao_serve_sem_gravar_nem_ensinar(Direction direcao, String qual) {
        // prova: 400 em categoryId · mata: kind não conferido; categoria invisível gravada; ensinar antes de recusar
        Transaction criada = lancado(direcao, null, "Teste Loja");
        UUID categoria = switch (qual) {
            case "GASTO" -> GASTO;
            case "RECEITA" -> RECEITA;
            case "TRANSFERENCIA" -> TRANSFERENCIA;
            default -> UUID.randomUUID();
        };

        recusaNoCampo(() -> corrigir(criada, categoria), "categoryId");

        assertThat(livro.linhas.get(criada.id())).isEqualTo(criada);
        assertThat(livro.ensinados).isEmpty();
        assertThat(livro.auditados).hasSize(1);
    }

    @Test
    void deve_distinguir_a_versao_velha_do_que_nao_existe_sem_ensinar() {
        // prova: 409 e 404 · mata: versão não conferida; 404 na versão velha; ensinar antes de a escrita pegar
        Transaction criada = lancado(Direction.DEBIT, null, "Teste Loja");
        corrigir(criada, GASTO);
        livro.ensinados.clear();

        assertThatThrownBy(() -> corrigir(criada, GASTO)).isInstanceOf(ConflitoException.class);
        assertThatThrownBy(() -> servico.categorize(new CategorizeTransaction.Command(ANA, UUID.randomUUID(), 0,
                GASTO, IP))).isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.categorize(new CategorizeTransaction.Command(UUID.randomUUID(), criada.id(),
                1, GASTO, IP))).isInstanceOf(RecursoNaoEncontradoException.class);

        assertThat(livro.ensinados).isEmpty();
    }

    @Test
    void deve_recusar_na_ordem_o_que_nao_existe_e_a_versao_velha_antes_de_olhar_a_categoria() {
        // prova: a ordem das recusas, 404, depois 409, depois a categoria · mata: categoria conferida antes da
        // transação ou antes da versão (400 no lugar de 404 ou de 409)
        Transaction criada = lancado(Direction.DEBIT, null, "Teste Loja");
        corrigir(criada, GASTO);
        UUID desconhecida = UUID.randomUUID();

        assertThatThrownBy(() -> corrigir(criada, desconhecida)).isInstanceOf(ConflitoException.class);
        assertThatThrownBy(() -> servico.categorize(new CategorizeTransaction.Command(ANA, UUID.randomUUID(), 0,
                desconhecida, IP))).isInstanceOf(RecursoNaoEncontradoException.class);
    }

    @Test
    void deve_manter_o_comando_sem_texto_no_to_string() {
        // prova: o comando não leva texto da pessoa · mata: campo de texto acrescentado ao record
        assertThat(new CategorizeTransaction.Command(ANA, ANA, 0, GASTO, IP).toString())
                .startsWith("Command[").doesNotContain(IP);
    }
}
