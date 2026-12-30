package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.DO_SISTEMA;
import static com.fintrack.transactions.application.LivroDeTeste.EM_DOLAR;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transfer;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0054: o par, a exclusão dele e o que uma perna recusa, sobre as portas em memória. */
class TransferenciaServiceTest {

    /** 04/03 às 02h de UTC: em São Paulo ainda é dia 03. */
    private static final Instant AGORA = Instant.parse("2026-03-04T02:00:00Z");
    private static final Instant ONTEM = Instant.parse("2026-03-02T15:00:00Z");
    private static final String IP = "203.0.113.7";
    private static final UUID DESCONHECIDA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000ff");

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private Transfer transferir(UUID de, UUID para, String valor, Instant quando) {
        return servico.transfer(new CreateTransfer.Command(ANA, de, para, Money.of(valor, "BRL"), quando,
                "test-descricao-reservada", IP));
    }

    private Transfer par() {
        Transfer par = transferir(MENOR, MAIOR, "30.00", ONTEM);
        livro.passos.clear();
        livro.auditados.clear();
        return par;
    }

    private static UpdateTransaction.Command edicao(Transaction t, UUID conta, String valor, Direction sentido,
            Instant quando, String descricao, String estabelecimento, UUID categoria, String nota,
            Boolean internacional, Set<String> limpos, List<String> tags) {
        return new UpdateTransaction.Command(ANA, t.id(), t.version(), conta,
                valor == null ? null : Money.of(valor, "BRL"), sentido, quando, descricao, estabelecimento, categoria,
                nota, internacional, limpos, tags, IP);
    }

    @Test
    void deve_criar_o_debito_e_o_credito_com_o_mesmo_grupo_valor_data_e_a_categoria_do_sistema() {
        // prova: a forma das duas pernas · mata: sentidos trocados; contas trocadas; grupo por perna; categoria nula;
        // categorySource NONE com categoria; uma perna PENDING; resposta diferente do gravado
        Transfer par = transferir(MAIOR, MENOR, "30.00", ONTEM);

        assertThat(par.debit()).isEqualTo(new Transaction(par.debit().id(), MAIOR, Money.of("30.00", "BRL"),
                Direction.DEBIT, Transaction.Status.POSTED, ONTEM, "test-descricao-reservada", null, DO_SISTEMA,
                Transaction.CategorySource.USER, Transaction.Origin.MANUAL, null, false, AGORA, 0, List.of(),
                par.transferGroupId(), null, null));
        assertThat(par.credit()).isEqualTo(new Transaction(par.credit().id(), MENOR, Money.of("30.00", "BRL"),
                Direction.CREDIT, Transaction.Status.POSTED, ONTEM, "test-descricao-reservada", null, DO_SISTEMA,
                Transaction.CategorySource.USER, Transaction.Origin.MANUAL, null, false, AGORA, 0, List.of(),
                par.transferGroupId(), null, null));
        assertThat(par.transferGroupId()).isNotNull().isNotIn(par.debit().id(), par.credit().id());
        assertThat(livro.linhas).containsOnlyKeys(par.debit().id(), par.credit().id());
        assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo("70.00");
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("130.00");
        // o motor não é consultado, e nada é ensinado
        assertThat(livro.consultados).isEmpty();
        assertThat(livro.ensinados).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_mover_as_contas_na_ordem_do_id_depois_das_linhas_e_dentro_da_transacao(boolean daMaior) {
        // prova: 4.5 regra 2 nas duas direções · mata: origem sempre primeiro (deadlock com o par contrário); saldo
        // antes das linhas; qualquer escrita fora da transação
        transferir(daMaior ? MAIOR : MENOR, daMaior ? MENOR : MAIOR, "1.00", ONTEM);

        assertThat(livro.passos).containsSubsequence("linha", "linha", "saldo:" + MENOR, "saldo:" + MAIOR)
                .noneMatch(p -> p.startsWith("fora:"));
        assertThat(livro.passos).filteredOn(p -> p.startsWith("saldo:")).hasSize(2);
    }

    static Stream<Arguments> recusas() {
        return Stream.of(
                Arguments.of("mesma conta", MENOR, MENOR, "1.00", "BRL", ONTEM, "toAccountId"),
                Arguments.of("origem desconhecida", DESCONHECIDA, MAIOR, "1.00", "BRL", ONTEM, "fromAccountId"),
                Arguments.of("destino desconhecido", MENOR, DESCONHECIDA, "1.00", "BRL", ONTEM, "toAccountId"),
                Arguments.of("valor em outra moeda", MENOR, MAIOR, "1.00", "USD", ONTEM, "amount"),
                Arguments.of("destino em outra moeda", MENOR, EM_DOLAR, "1.00", "BRL", ONTEM, "toAccountId"),
                Arguments.of("origem em outra moeda", EM_DOLAR, MENOR, "1.00", "USD", ONTEM, "toAccountId"),
                Arguments.of("zero", MENOR, MAIOR, "0.00", "BRL", ONTEM, "amount"),
                Arguments.of("negativo", MENOR, MAIOR, "-1.00", "BRL", ONTEM, "amount"),
                Arguments.of("amanhã no fuso", MENOR, MAIOR, "1.00", "BRL", Instant.parse("2026-03-04T03:00:00Z"),
                        "bookedAt"),
                Arguments.of("antes de 1900", MENOR, MAIOR, "1.00", "BRL", Instant.parse("1899-12-31T12:00:00Z"),
                        "bookedAt"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("recusas")
    void deve_recusar_no_campo_sem_gravar_nada(String caso, UUID de, UUID para, String valor, String moeda,
            Instant quando, String campo) {
        // prova: D4 e as regras da M-0049 · mata: par na mesma conta; moeda só do valor conferida; data e valor sem a
        // regra do lançamento; erro no campo errado; uma perna gravada antes da recusa
        assertThatThrownBy(() -> servico.transfer(new CreateTransfer.Command(ANA, de, para, Money.of(valor, moeda),
                quando, "Teste", IP)))
                .isInstanceOfSatisfying(CampoInvalidoException.class,
                        e -> assertThat(e.campo()).as(caso).isEqualTo(campo));

        assertThat(livro.linhas).isEmpty();
        assertThat(livro.auditados).isEmpty();
        assertThat(livro.passos).noneMatch(p -> p.contains("saldo"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_recusar_no_campo_da_conta_que_foi_excluida_no_meio(boolean aOrigem) {
        // prova: zero linhas no saldo desfaz tudo · mata: retorno do movimento ignorado; campo fixo
        livro.contaSumida = aOrigem ? MENOR : MAIOR;

        assertThatThrownBy(() -> transferir(MENOR, MAIOR, "1.00", ONTEM))
                .isInstanceOfSatisfying(CampoInvalidoException.class,
                        e -> assertThat(e.campo()).isEqualTo(aOrigem ? "fromAccountId" : "toAccountId"));
        assertThat(livro.auditados).isEmpty();
    }

    @Test
    void deve_auditar_as_duas_pernas_sem_valor_nem_texto() {
        // prova: a trilha · mata: uma perna só; o id do grupo no lugar do da perna; descrição ou valor nos detalhes;
        // o valor ou o texto no toString do comando e do par
        CreateTransfer.Command comando = new CreateTransfer.Command(ANA, MENOR, MAIOR, Money.of("98.76", "BRL"), ONTEM,
                "test-descricao-reservada", IP);

        Transfer par = servico.transfer(comando);

        assertThat(livro.auditados).extracting(e -> e.acao() + " " + e.idDaEntidade())
                .containsExactlyInAnyOrder("TRANSACTION_CREATED " + par.debit().id(),
                        "TRANSACTION_CREATED " + par.credit().id());
        assertThat(livro.auditados).allSatisfy(e -> assertThat(String.valueOf(e.detalhes()))
                .doesNotContain("98.76", "reservada"));
        assertThat(comando.toString() + par).doesNotContain("98.76", "reservada", IP);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_apagar_as_duas_pela_ordem_do_id_e_devolver_os_dois_saldos(boolean peloDebito) {
        // prova: uma apaga as duas, linhas pelo id e depois contas pelo id · mata: apagar só a pedida; a pedida
        // primeiro (deadlock com a exclusão da outra); na ordem em que a busca devolveu; devolver um saldo só
        Transfer par = par();
        List<UUID> emOrdem = Stream.of(par.debit().id(), par.credit().id())
                .sorted((a, b) -> a.toString().compareTo(b.toString())).toList();

        servico.delete(ANA, peloDebito ? par.debit().id() : par.credit().id(), IP);

        assertThat(livro.linhas).isEmpty();
        assertThat(livro.excluidas).isEqualTo(emOrdem);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("100.00");
        assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo("100.00");
        assertThat(livro.passos).containsSubsequence("linha", "linha", "saldo:" + MENOR, "saldo:" + MAIOR)
                .noneMatch(p -> p.startsWith("fora:"));
        assertThat(livro.auditados).extracting(e -> e.acao() + " " + e.idDaEntidade())
                .containsExactlyInAnyOrder("TRANSACTION_DELETED " + par.debit().id(),
                        "TRANSACTION_DELETED " + par.credit().id());
        assertThatThrownBy(() -> servico.delete(ANA, par.debit().id(), IP))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.delete(ANA, par.credit().id(), IP))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("100.00");
    }

    private Transaction pernaGravada(String id, UUID conta, Direction sentido, UUID grupo) {
        Transaction perna = new Transaction(UUID.fromString(id), conta, Money.of("10.00", "BRL"), sentido,
                Transaction.Status.POSTED, ONTEM, "Teste", null, DO_SISTEMA, Transaction.CategorySource.USER,
                Transaction.Origin.MANUAL, null, false, AGORA, 0, List.of(), grupo, null, null);
        livro.linhas.put(perna.id(), perna);
        return perna;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_devolver_os_saldos_na_ordem_do_id_da_conta_e_nao_na_das_linhas(boolean peloDebito) {
        // prova: 4.5 regra 2 na exclusão · mata: contas movidas na ordem em que as linhas foram excluídas (deadlock
        // com a transferência, que as trava pelo id); os ids das pernas aqui são escolhidos, e não sorteados
        UUID grupo = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000f0");
        Transaction naMaior = pernaGravada("0198a1b2-c3d4-7e5f-8a9b-0000000000d1", MAIOR, Direction.DEBIT, grupo);
        Transaction naMenor = pernaGravada("0198a1b2-c3d4-7e5f-8a9b-0000000000d2", MENOR, Direction.CREDIT, grupo);

        servico.delete(ANA, peloDebito ? naMaior.id() : naMenor.id(), IP);

        assertThat(livro.excluidas).containsExactly(naMaior.id(), naMenor.id());
        assertThat(livro.passos).containsSubsequence("linha", "linha", "saldo:" + MENOR, "saldo:" + MAIOR);
    }

    @Test
    void deve_dar_404_sem_apagar_quando_so_uma_perna_esta_viva() {
        // prova: «sem a segunda linha viva, 404» · mata: apagar a perna que sobrou e devolver um saldo só
        Transfer par = par();
        livro.linhas.remove(par.credit().id());

        assertThatThrownBy(() -> servico.delete(ANA, par.debit().id(), IP))
                .isInstanceOf(RecursoNaoEncontradoException.class);

        assertThat(livro.linhas).containsOnlyKeys(par.debit().id());
        assertThat(livro.passos).noneMatch(p -> p.contains("linha") || p.contains("saldo"));
        assertThat(livro.auditados).isEmpty();
    }

    @Test
    void deve_apagar_so_o_lancamento_comum_mesmo_havendo_transferencia() {
        // prova: o par é o do grupo · mata: apagar toda linha com grupo, ou tratar o comum como perna
        Transfer par = par();
        Transaction comum = servico.create(new CreateTransaction.Command(ANA, MENOR, Money.of("5.00", "BRL"),
                Direction.DEBIT, ONTEM, "Teste", null, null, null, false, List.of(), null, null, IP));
        Transfer outro = transferir(MAIOR, MENOR, "2.00", ONTEM);

        servico.delete(ANA, comum.id(), IP);
        assertThat(livro.linhas).hasSize(4);
        servico.delete(ANA, outro.credit().id(), IP);

        assertThat(livro.linhas).containsOnlyKeys(par.debit().id(), par.credit().id());
    }

    static Stream<Arguments> edicoesRecusadas() {
        return Stream.<Arguments>of(
                caso("conta", t -> edicao(t, MAIOR, null, null, null, null, null, null, null, null, Set.of(), null)),
                caso("valor", t -> edicao(t, null, "1.00", null, null, null, null, null, null, null, Set.of(), null)),
                caso("valor igual ao atual",
                        t -> edicao(t, null, "30.00", null, null, null, null, null, null, null, Set.of(), null)),
                caso("sentido", t -> edicao(t, null, null, Direction.CREDIT, null, null, null, null, null, null,
                        Set.of(), null)),
                caso("data", t -> edicao(t, null, null, null, ONTEM, null, null, null, null, null, Set.of(), null)),
                caso("descrição",
                        t -> edicao(t, null, null, null, null, "Teste", null, null, null, null, Set.of(), null)),
                caso("estabelecimento",
                        t -> edicao(t, null, null, null, null, null, "Teste", null, null, null, Set.of(), null)),
                caso("categoria", t -> edicao(t, null, null, null, null, null, null, LivroDeTeste.GASTO, null, null,
                        Set.of(), null)),
                caso("limpar a categoria", t -> edicao(t, null, null, null, null, null, null, null, null, null,
                        Set.of("categoryId"), null)),
                caso("limpar o estabelecimento", t -> edicao(t, null, null, null, null, null, null, null, null, null,
                        Set.of("merchantName"), null)),
                caso("internacional",
                        t -> edicao(t, null, null, null, null, null, null, null, null, false, Set.of(), null)),
                caso("nota junto com valor",
                        t -> edicao(t, null, "1.00", null, null, null, null, null, "Teste", null, Set.of(), null)),
                caso("tags junto com descrição", t -> edicao(t, null, null, null, null, "Teste", null, null, null,
                        null, Set.of(), List.of("test-tag"))));
    }

    private interface Edicao extends java.util.function.Function<Transaction, UpdateTransaction.Command> {
    }

    private static Arguments caso(String nome, Edicao edicao) {
        return Arguments.of(nome, edicao);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("edicoesRecusadas")
    void deve_recusar_com_409_o_que_nao_e_nota_nem_tag_na_perna(String nome, Edicao edicao) {
        // prova: o resto é 409, inclusive misturado · mata: campo esquecido na lista; recusar só quando o valor muda;
        // gravar a parte permitida antes de recusar
        Transfer par = par();

        assertThatThrownBy(() -> servico.update(edicao.apply(par.debit()))).isInstanceOf(ConflitoException.class);

        assertThat(livro.linhas.get(par.debit().id())).isEqualTo(par.debit());
        assertThat(livro.linhas.get(par.credit().id())).isEqualTo(par.credit());
        assertThat(livro.passos).noneMatch(p -> p.contains("linha") || p.contains("saldo") || p.contains("tags"));
        assertThat(livro.auditados).isEmpty();
    }

    @Test
    void deve_mudar_nota_e_tags_so_da_perna_editada_e_limpa_las() {
        // prova: notes e tags valem para uma perna · mata: 409 em tudo; a outra perna junto; limpar a nota recusado;
        // o grupo perdido na edição
        Transfer par = par();

        Transaction editada = servico.update(edicao(par.credit(), null, null, null, null, null, null, null,
                "test-nota", null, Set.of(), List.of("test-tag")));

        assertThat(editada.notes()).isEqualTo("test-nota");
        assertThat(editada.tags()).containsExactly("test-tag");
        assertThat(editada.version()).isEqualTo(1);
        assertThat(editada.transferGroupId()).isEqualTo(par.transferGroupId());
        assertThat(livro.linhas.get(par.debit().id())).isEqualTo(par.debit());
        assertThat(livro.auditados).singleElement()
                .satisfies(e -> assertThat(e.detalhes()).isEqualTo(Map.of("fields", List.of("notes", "tags"))));
        Transaction limpa = servico.update(edicao(editada, null, null, null, null, null, null, null, null, null,
                Set.of("notes"), List.of()));
        assertThat(limpa.notes()).isNull();
        assertThat(limpa.tags()).isEmpty();
        assertThat(livro.passos).noneMatch(p -> p.contains("saldo"));
    }

    @Test
    void deve_dar_409_a_correcao_de_categoria_de_uma_perna_sem_ensinar_regra() {
        // prova: o PUT também · mata: 400 de categoria-sentido no lugar do 409; aprender com a perna
        Transfer par = par();

        for (UUID categoria : List.of(LivroDeTeste.GASTO, DESCONHECIDA, DO_SISTEMA)) {
            assertThatThrownBy(() -> servico.categorize(
                    new CategorizeTransaction.Command(ANA, par.debit().id(), 0, categoria, IP)))
                    .isInstanceOf(ConflitoException.class);
        }
        assertThat(livro.ensinados).isEmpty();
        assertThat(livro.linhas.get(par.debit().id())).isEqualTo(par.debit());
    }
}
