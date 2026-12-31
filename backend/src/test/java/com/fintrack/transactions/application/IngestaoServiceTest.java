package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeIngestao.ANA;
import static com.fintrack.transactions.application.LivroDeIngestao.CONEXAO;
import static com.fintrack.transactions.application.LivroDeIngestao.CONEXAO_ANTIGA;
import static com.fintrack.transactions.application.LivroDeIngestao.DESCONHECIDA;
import static com.fintrack.transactions.application.LivroDeIngestao.DE_OUTRA_CONEXAO;
import static com.fintrack.transactions.application.LivroDeIngestao.DE_TRANSFERENCIA;
import static com.fintrack.transactions.application.LivroDeIngestao.GASTO;
import static com.fintrack.transactions.application.LivroDeIngestao.MAIOR;
import static com.fintrack.transactions.application.LivroDeIngestao.MANUAL;
import static com.fintrack.transactions.application.LivroDeIngestao.MENOR;
import static com.fintrack.transactions.application.LivroDeIngestao.RECEITA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.IngestTransactions.Item;
import com.fintrack.transactions.application.port.in.IngestTransactions.Report;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transaction.CategorySource;
import com.fintrack.transactions.application.port.in.Transaction.Origin;
import com.fintrack.transactions.application.port.in.Transaction.Status;
import com.fintrack.transactions.application.port.out.IngestionStore.Stored;
import com.fintrack.transactions.domain.Direction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0066: a ingestão contra as portas em memória. Agora é 2026-03-04, 09h em São Paulo. */
@Tag("seguranca")
class IngestaoServiceTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");
    private static final Instant ONTEM = Instant.parse("2026-03-03T15:00:00Z");

    private final LivroDeIngestao livro = new LivroDeIngestao();
    private final IngestionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private static Item item(String id, UUID conta, String valor, IngestTransactions.Direction sentido,
            Status estado, Instant quando, String descricao) {
        return new Item(id, conta, Money.of(valor, "BRL"), sentido, estado, quando, descricao, null);
    }

    private static Item saida(String id, String valor) {
        return item(id, MENOR, valor, IngestTransactions.Direction.DEBIT, Status.POSTED, ONTEM, "Teste Padaria");
    }

    private static Item pendente(String id, String valor) {
        return item(id, MENOR, valor, IngestTransactions.Direction.DEBIT, Status.PENDING, ONTEM, "Teste Padaria");
    }

    private Report doBanco(Item... itens) {
        return servico.ingest(new IngestTransactions.Batch(ANA, CONEXAO, Origin.AGGREGATOR, List.of(itens)));
    }

    private Report doArquivo(Origin formato, Item... itens) {
        return servico.ingest(new IngestTransactions.Batch(ANA, null, formato, List.of(itens)));
    }

    private static Item noArquivo(String id, String valor, String descricao) {
        return item(id, MANUAL, valor, IngestTransactions.Direction.DEBIT, Status.POSTED, ONTEM, descricao);
    }

    private Transaction linha(String id) {
        return livro.unica(id).transaction();
    }

    private static Transaction existente(UUID conta, String valor, Direction sentido, Instant quando, String descricao,
            Origin origem, Status estado) {
        return new Transaction(UUID.randomUUID(), conta, Money.of(valor, "BRL"), sentido, estado, quando, descricao,
                null, null, CategorySource.NONE, origem, null, false, AGORA, 0, List.of(), null, null, null);
    }

    private Transaction manual(String valor, Instant quando, String descricao) {
        return livro.semear(existente(MENOR, valor, Direction.DEBIT, quando, descricao, Origin.MANUAL, Status.POSTED),
                null, null, false);
    }

    private void excluir(String id) {
        Stored s = livro.unica(id);
        livro.linhas.put(s.transaction().id(),
                new Stored(s.transaction(), s.connectionId(), s.externalId(), true, false));
        if (s.transaction().status() == Status.POSTED) {
            livro.saldos.merge(s.transaction().accountId(),
                    s.transaction().direction().effect(s.transaction().amount()).amount().negate(),
                    java.math.BigDecimal::add);
        }
    }

    // ---- criar --------------------------------------------------------------------------------------------------

    @Test
    void deve_gravar_as_novas_com_origem_categoria_e_saldo() {
        // prova: o caminho feliz · mata: sentido trocado; categoria pedida com o tipo errado; pendente no saldo;
        // origem MANUAL; sem a conexão ou o id externo; relatório trocado
        Report r = doBanco(saida("test-1", "30.00"),
                item("test-2", MENOR, "100.00", IngestTransactions.Direction.CREDIT, Status.POSTED, ONTEM, "Teste"),
                pendente("test-3", "5.00"));

        assertThat(r).isEqualTo(new Report(3, 0, 0, 0, 0));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("70.00");
        Transaction debito = linha("test-1");
        assertThat(debito.direction()).isEqualTo(Direction.DEBIT);
        assertThat(debito.origin()).isEqualTo(Origin.AGGREGATOR);
        assertThat(debito.status()).isEqualTo(Status.POSTED);
        assertThat(debito.bookedAt()).isEqualTo(ONTEM);
        assertThat(debito.categoryId()).isEqualTo(GASTO);
        assertThat(debito.categorySource()).isEqualTo(CategorySource.RULE);
        assertThat(linha("test-2").categoryId()).isEqualTo(RECEITA);
        assertThat(linha("test-3").status()).isEqualTo(Status.PENDING);
        assertThat(livro.unica("test-1").connectionId()).isEqualTo(CONEXAO);
    }

    @Test
    void deve_ficar_sem_categoria_quando_nenhuma_regra_casa() {
        // prova: origem NONE · mata: categoria inventada; source RULE com categoria nula
        livro.temRegra = false;

        doBanco(saida("test-1", "30.00"));

        assertThat(linha("test-1").categoryId()).isNull();
        assertThat(linha("test-1").categorySource()).isEqualTo(CategorySource.NONE);
    }

    @Test
    void deve_publicar_um_evento_por_nova_so_com_ids_e_registrar_sem_ator() {
        // prova: outbox e trilha · mata: evento fora da transação; valor ou texto no evento; um evento por lote; ator
        doBanco(saida("test-1", "30.00"), pendente("test-2", "5.00"));

        assertThat(livro.eventos).hasSize(2).allSatisfy(e -> {
            assertThat(e.eventType()).isEqualTo("TransactionCreated");
            assertThat(e.aggregateType()).isEqualTo("Transaction");
            assertThat(e.data().keySet()).containsExactlyInAnyOrder("userId", "accountId", "transactionId");
            assertThat(e.data()).containsEntry("userId", ANA).containsEntry("accountId", MENOR)
                    .containsEntry("transactionId", e.aggregateId());
        });
        assertThat(livro.eventos).extracting(e -> e.aggregateId())
                .containsExactlyInAnyOrder(linha("test-1").id(), linha("test-2").id());
        assertThat(livro.auditados).hasSize(2).allSatisfy(a -> {
            assertThat(a.acao()).isEqualTo("TRANSACTION_CREATED");
            assertThat(a.ator()).isNull();
            assertThat(String.valueOf(a.detalhes())).doesNotContain("Teste", "30.00");
        });
        assertThat(livro.passos).noneMatch(p -> p.startsWith("fora:"));
    }

    @Test
    void deve_ignorar_o_lote_repetido() {
        // prova: idempotência · mata: segunda linha; saldo duas vezes; versão subindo sem mudança; evento de novo
        Item[] lote = {saida("test-1", "30.00"), pendente("test-2", "5.00")};
        doBanco(lote);
        livro.passos.clear();

        assertThat(doBanco(lote)).isEqualTo(new Report(0, 0, 2, 0, 0));

        assertThat(livro.linhas).hasSize(2);
        assertThat(linha("test-1").version()).isZero();
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-30.00");
        assertThat(livro.eventos).hasSize(2);
        assertThat(livro.passos).noneMatch(p -> p.startsWith("saldo:") || p.startsWith("linha:"));
    }

    @Test
    void deve_contar_uma_vez_o_id_repetido_no_mesmo_lote() {
        // prova: repetição dentro do lote, a última vale · mata: duas linhas; a primeira vale; saldo somado duas vezes
        assertThat(doBanco(saida("test-1", "30.00"), saida("test-1", "31.00")))
                .isEqualTo(new Report(1, 0, 1, 0, 0));

        assertThat(linha("test-1").amount()).isEqualTo(Money.of("31.00", "BRL"));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-31.00");
    }

    // ---- atualizar ----------------------------------------------------------------------------------------------

    @Test
    void deve_efetivar_a_pendente_na_mesma_linha_e_somar_uma_vez() {
        // prova: pendente vira efetivada · mata: linha nova; saldo não somado ou somado duas vezes; evento de novo
        doBanco(pendente("test-1", "5.00"));
        UUID id = linha("test-1").id();

        assertThat(doBanco(saida("test-1", "5.50"))).isEqualTo(new Report(0, 1, 0, 0, 0));
        doBanco(saida("test-1", "5.50"));

        assertThat(linha("test-1").id()).isEqualTo(id);
        assertThat(linha("test-1").status()).isEqualTo(Status.POSTED);
        assertThat(linha("test-1").version()).isEqualTo(1);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-5.50");
        assertThat(livro.eventos).hasSize(1);
    }

    @Test
    void deve_ignorar_inteira_a_pendente_atrasada_de_uma_efetivada() {
        // prova: efetivada não volta, e a versão velha não regrava · mata: status regride; valor velho aplicado
        doBanco(saida("test-1", "30.00"));

        assertThat(doBanco(pendente("test-1", "99.00"))).isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(linha("test-1").status()).isEqualTo(Status.POSTED);
        assertThat(linha("test-1").amount()).isEqualTo(Money.of("30.00", "BRL"));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-30.00");
    }

    @Test
    void deve_atualizar_o_que_e_do_provedor_e_manter_o_que_e_da_pessoa() {
        // prova: valor, data, texto e estabelecimento vêm; categoria, nota e tag ficam · mata: recategorizar; apagar
        // nota ou tag; saldo com o valor novo inteiro em vez da diferença
        doBanco(saida("test-1", "30.00"));
        Stored s = livro.unica("test-1");
        Transaction t = s.transaction();
        UUID escolhida = UUID.randomUUID();
        livro.linhas.put(t.id(), new Stored(new Transaction(t.id(), t.accountId(), t.amount(), t.direction(),
                t.status(), t.bookedAt(), t.description(), t.merchantName(), escolhida, CategorySource.USER,
                t.origin(), "test-nota", t.international(), t.createdAt(), t.version(), List.of("viagem"), null, null,
                null), s.connectionId(), s.externalId(), false, false));
        Instant outroDia = Instant.parse("2026-03-02T15:00:00Z");

        Report r = doBanco(new Item("test-1", MENOR, Money.of("32.10", "BRL"), IngestTransactions.Direction.DEBIT,
                Status.POSTED, outroDia, "Teste Novo Texto", "Teste Loja"));

        assertThat(r).isEqualTo(new Report(0, 1, 0, 0, 0));
        Transaction depois = linha("test-1");
        assertThat(depois.amount()).isEqualTo(Money.of("32.10", "BRL"));
        assertThat(depois.bookedAt()).isEqualTo(outroDia);
        assertThat(depois.description()).isEqualTo("Teste Novo Texto");
        assertThat(depois.merchantName()).isEqualTo("Teste Loja");
        assertThat(depois.categoryId()).isEqualTo(escolhida);
        assertThat(depois.categorySource()).isEqualTo(CategorySource.USER);
        assertThat(depois.notes()).isEqualTo("test-nota");
        assertThat(depois.tags()).containsExactly("viagem");
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-32.10");
    }

    @ParameterizedTest
    @ValueSource(strings = {"valor", "data", "texto", "estabelecimento"})
    void deve_contar_como_atualizada_quando_muda_so_um_campo(String campo) {
        // prova: cada campo da comparação · mata: campo fora da comparação (mudança perdida em silêncio)
        doBanco(saida("test-1", "30.00"));
        Item mudado = new Item("test-1", MENOR, Money.of(campo.equals("valor") ? "30.01" : "30.00", "BRL"),
                IngestTransactions.Direction.DEBIT, Status.POSTED,
                campo.equals("data") ? ONTEM.minusSeconds(86_400) : ONTEM,
                campo.equals("texto") ? "Teste Outro" : "Teste Padaria",
                campo.equals("estabelecimento") ? "Teste Loja" : null);

        assertThat(doBanco(mudado)).isEqualTo(new Report(0, 1, 0, 0, 0));
        assertThat(linha("test-1").version()).isEqualTo(1);
    }

    @Test
    void deve_inverter_o_saldo_e_recategorizar_quando_o_sentido_muda() {
        // prova: categoria de gasto não fica numa entrada · mata: categoria antiga mantida; saldo sem inverter
        doBanco(saida("test-1", "30.00"));

        doBanco(item("test-1", MENOR, "30.00", IngestTransactions.Direction.CREDIT, Status.POSTED, ONTEM,
                "Teste Padaria"));

        assertThat(linha("test-1").categoryId()).isEqualTo(RECEITA);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("30.00");
    }

    @Test
    void deve_manter_a_categoria_de_transferencia_quando_o_sentido_muda() {
        // prova: «Transferência» vale nos dois sentidos · mata: a escolha da pessoa trocada pela regra
        doBanco(saida("test-1", "30.00"));
        Stored s = livro.unica("test-1");
        Transaction t = s.transaction();
        livro.linhas.put(t.id(), new Stored(new Transaction(t.id(), t.accountId(), t.amount(), t.direction(),
                t.status(), t.bookedAt(), t.description(), null, DE_TRANSFERENCIA, CategorySource.USER, t.origin(),
                null, false, t.createdAt(), 0, List.of(), null, null, null), CONEXAO, "test-1", false, false));

        doBanco(item("test-1", MENOR, "30.00", IngestTransactions.Direction.CREDIT, Status.POSTED, ONTEM,
                "Teste Padaria"));

        assertThat(linha("test-1").categoryId()).isEqualTo(DE_TRANSFERENCIA);
    }

    @Test
    void deve_recusar_a_transacao_que_muda_de_conta() {
        // prova: a linha não troca de conta · mata: mover a linha; segunda linha na outra conta
        doBanco(saida("test-1", "30.00"));

        Report r = doBanco(item("test-1", MAIOR, "30.00", IngestTransactions.Direction.DEBIT, Status.POSTED, ONTEM,
                "Teste Padaria"));

        assertThat(r).isEqualTo(new Report(0, 0, 0, 0, 1));
        assertThat(linha("test-1").accountId()).isEqualTo(MENOR);
        assertThat(livro.saldos.get(MAIOR)).isEqualByComparingTo("0");
    }

    @Test
    void nao_deve_recriar_nem_atualizar_o_que_a_pessoa_apagou() {
        // prova: apagada não volta · mata: busca que ignora as excluídas; update que ressuscita
        doBanco(pendente("test-1", "5.00"));
        excluir("test-1");

        assertThat(doBanco(saida("test-1", "9.00"))).isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(livro.unica("test-1").deleted()).isTrue();
        assertThat(linha("test-1").amount()).isEqualTo(Money.of("5.00", "BRL"));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("0");
    }

    /** O arquivo já gravado: {@code test-1}, saída de 30,00 ontem. */
    private Transaction doPrimeiroArquivo() {
        doArquivo(Origin.OFX, noArquivo("test-1", "30.00", "Teste Padaria"));
        return linha("test-1");
    }

    @ParameterizedTest
    @CsvSource({
        "30.00, DEBIT, 2026-03-02T15:00:00Z", "30.01, DEBIT, 2026-03-03T15:00:00Z",
        "30.00, CREDIT, 2026-03-03T15:00:00Z"})
    void deve_recusar_sem_mudar_a_linha_quando_o_id_do_arquivo_volta_com_outro_dia_valor_ou_sentido(String valor,
            IngestTransactions.Direction sentido, Instant quando) {
        // prova: G12, o código reaproveitado é outro gasto e a M-0071 precisa avisar · mata: contar como igual; sem
        // comparar a data (1ª linha), o valor (2ª) ou o sentido (3ª); arquivo que regrava a linha
        Transaction antes = doPrimeiroArquivo();

        Report r = doArquivo(Origin.OFX,
                item("test-1", MANUAL, valor, sentido, Status.POSTED, quando, "Teste Padaria"));

        assertThat(r).isEqualTo(new Report(0, 0, 0, 0, 1));
        assertThat(livro.linhas).hasSize(1);
        assertThat(linha("test-1")).isEqualTo(antes);
        assertThat(livro.saldos.get(MANUAL)).isEqualByComparingTo("-30.00");
        assertThat(livro.eventos).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({
        "Teste Outra, , 2026-03-03T15:00:00Z", "Teste Padaria, Teste Loja, 2026-03-03T15:00:00Z",
        "Teste Padaria, , 2026-03-03T18:00:00Z",
        // 23h de ontem em São Paulo: outro dia em UTC
        "Teste Padaria, , 2026-03-04T02:00:00Z"})
    void deve_contar_como_igual_quando_so_o_texto_ou_a_hora_mudam_no_arquivo(String descricao, String loja,
            Instant quando) {
        // prova: G12, o texto varia entre exportações, e a data é o dia no fuso · mata: recusar pela descrição (1ª) ou
        // pelo estabelecimento (2ª); comparar o instante (3ª); regravar o texto
        Transaction antes = doPrimeiroArquivo();

        Report r = doArquivo(Origin.OFX, new Item("test-1", MANUAL, Money.of("30.00", "BRL"),
                IngestTransactions.Direction.DEBIT, Status.POSTED, quando, descricao, loja));

        assertThat(r).isEqualTo(new Report(0, 0, 1, 0, 0));
        assertThat(linha("test-1")).isEqualTo(antes);
        assertThat(linha("test-1").origin()).isEqualTo(Origin.OFX);
        assertThat(livro.unica("test-1").connectionId()).isNull();
    }

    @Test
    void deve_contar_como_igual_a_do_arquivo_que_a_pessoa_apagou_sem_comparar() {
        // prova: G12, a apagada não volta e não há o que avisar · mata: comparar antes de olhar a exclusão (recusada);
        // recriar
        doPrimeiroArquivo();
        excluir("test-1");

        assertThat(doArquivo(Origin.OFX, noArquivo("test-1", "99.00", "Teste Outra")))
                .isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(livro.linhas).hasSize(1);
        assertThat(livro.unica("test-1").deleted()).isTrue();
        assertThat(livro.saldos.get(MANUAL)).isEqualByComparingTo("0");
    }

    // ---- a pendente que some ------------------------------------------------------------------------------------

    private int retirar(Instant desde, String... vistos) {
        return servico.withdraw(new IngestTransactions.Window(ANA, CONEXAO, desde, Set.of(vistos)));
    }

    @Test
    void deve_retirar_so_a_pendente_da_janela_que_o_provedor_deixou_de_mandar() {
        // prova: só pendente, da conexão, dentro da janela e não vista · mata: retirar a efetivada, a vista, a de
        // antes da janela
        Instant antiga = ONTEM.minusSeconds(10 * 86_400);
        doBanco(pendente("test-some", "5.00"), pendente("test-fica", "6.00"), saida("test-efetivada", "7.00"),
                item("test-antiga", MENOR, "8.00", IngestTransactions.Direction.DEBIT, Status.PENDING, antiga, "Teste"));

        assertThat(retirar(ONTEM.minusSeconds(86_400), "test-fica")).isEqualTo(1);

        assertThat(livro.unica("test-some").deleted()).isTrue();
        assertThat(livro.unica("test-some").withdrawn()).isTrue();
        assertThat(livro.linhas.values()).filteredOn(Stored::deleted).hasSize(1);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-7.00");
        assertThat(livro.passos).noneMatch(p -> p.startsWith("fora:"));
    }

    @Test
    void deve_devolver_a_retirada_quando_o_provedor_a_manda_de_novo() {
        // prova: volta na mesma linha · mata: tratar como apagada pela pessoa; linha nova; evento de novo
        doBanco(pendente("test-1", "5.00"));
        UUID id = linha("test-1").id();
        retirar(ONTEM.minusSeconds(86_400));

        assertThat(doBanco(saida("test-1", "5.00"))).isEqualTo(new Report(0, 1, 0, 0, 0));

        assertThat(linha("test-1").id()).isEqualTo(id);
        assertThat(livro.unica("test-1").deleted()).isFalse();
        assertThat(livro.unica("test-1").withdrawn()).isFalse();
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-5.00");
        assertThat(livro.eventos).hasSize(1);
    }

    @Test
    void deve_devolver_a_retirada_que_volta_igual() {
        // prova: voltar já é mudança · mata: comparar só os campos e deixá-la retirada
        doBanco(pendente("test-1", "5.00"));
        retirar(ONTEM.minusSeconds(86_400));

        assertThat(doBanco(pendente("test-1", "5.00"))).isEqualTo(new Report(0, 1, 0, 0, 0));

        assertThat(livro.unica("test-1").deleted()).isFalse();
    }

    @Test
    void nao_deve_devolver_a_retirada_quando_a_conta_some_no_meio() {
        // prova: a que volta trava a conta mesmo sem nada a somar · mata: só mover a conta quando há diferença (a
        // pendente volta numa conta excluída)
        doBanco(pendente("test-1", "5.00"));
        retirar(ONTEM.minusSeconds(86_400));
        livro.contaSumida = MENOR;

        assertThatThrownBy(() -> doBanco(pendente("test-1", "5.00"))).isInstanceOf(ConflitoException.class);

        assertThat(livro.unica("test-1").withdrawn()).isTrue();
    }

    // ---- recusas ------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
        "conta-desconhecida", "conta-manual", "conta-de-outra-conexao", "zero", "negativo", "antes-de-1900",
        "alem-de-cinco-anos", "id-vazio", "id-longo-demais", "id-com-nulo", "id-surrogate-alto",
        "id-surrogate-baixo", "grande-demais"})
    void deve_recusar_so_o_item_invalido_e_gravar_o_resto(String caso) {
        // prova: cada recusa, sem derrubar o lote · mata: exceção no lote; item gravado; conta fora da conexão aceita
        UUID conta = switch (caso) {
            case "conta-desconhecida" -> DESCONHECIDA;
            case "conta-manual" -> MANUAL;
            case "conta-de-outra-conexao" -> DE_OUTRA_CONEXAO;
            default -> MENOR;
        };
        String valor = switch (caso) {
            case "zero" -> "0.00";
            case "negativo" -> "-1.00";
            case "grande-demais" -> "1000000000000000.00";
            default -> "1.00";
        };
        Instant quando = switch (caso) {
            case "antes-de-1900" -> Instant.parse("1899-12-31T12:00:00Z");
            case "alem-de-cinco-anos" -> Instant.parse("2031-03-05T12:00:00Z");
            default -> ONTEM;
        };

        String idExterno = switch (caso) {
            case "id-vazio" -> " ";
            case "id-longo-demais" -> "a".repeat(501);
            case "id-com-nulo" -> "test-\u0000";
            case "id-surrogate-alto" -> "test-\uD800";
            case "id-surrogate-baixo" -> "test-\uDC00-fim";
            default -> "test-ruim";
        };

        Report r = doBanco(item(idExterno, conta, valor,
                IngestTransactions.Direction.DEBIT, Status.POSTED, quando, "Teste"), saida("test-boa", "2.00"));

        assertThat(r).isEqualTo(new Report(1, 0, 0, 0, 1));
        assertThat(livro.linhas).hasSize(1);
        assertThat(linha("test-boa")).isNotNull();
    }

    @Test
    void deve_aceitar_o_id_externo_de_quinhentos_caracteres() {
        // prova: o teto do id é fechado · mata: limite exclusivo
        assertThat(doBanco(saida("a".repeat(500), "1.00")).created()).isOne();
    }

    @Test
    void deve_aceitar_o_id_externo_com_par_de_surrogates() {
        // prova: só o surrogate sem par é recusado · mata: recusar todo caractere fora do plano básico
        assertThat(doBanco(saida("test-\uD83D\uDE00", "1.00")).created()).isOne();
    }

    @ParameterizedTest
    @CsvSource({"1900-01-01T12:00:00Z", "2031-03-04T12:00:00Z"})
    void deve_aceitar_os_dois_dias_do_limite(Instant quando) {
        // prova: a faixa é fechada · mata: limite exclusivo
        assertThat(doBanco(item("test-1", MENOR, "1.00", IngestTransactions.Direction.DEBIT, Status.POSTED, quando,
                "Teste")).created()).isEqualTo(1);
    }

    @Test
    void deve_recusar_o_arquivo_em_conta_conectada() {
        // prova: não somar o que o banco já envia · mata: conferir a conexão só no provedor
        assertThat(doArquivo(Origin.CSV, saida("test-1", "1.00"))).isEqualTo(new Report(0, 0, 0, 0, 1));
        assertThat(livro.linhas).isEmpty();
    }

    @Test
    void deve_recusar_tudo_quando_a_pessoa_nao_esta_ativa() {
        // prova: sem perfil não há fuso · mata: fuso padrão inventado; exceção que o consumidor repetiria para sempre
        livro.semPerfil = true;

        assertThat(doBanco(saida("test-1", "1.00"))).isEqualTo(new Report(0, 0, 0, 0, 1));
        assertThat(livro.linhas).isEmpty();
    }

    @Test
    void deve_recusar_o_lote_mal_montado() {
        // prova: erro de quem chama · mata: lote sem teto; arquivo com conexão; banco sem conexão; origem manual
        List<Item> muitos = new ArrayList<>(Collections.nCopies(501, saida("test-1", "1.00")));

        assertThatThrownBy(() -> new IngestTransactions.Batch(ANA, CONEXAO, Origin.AGGREGATOR, muitos))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IngestTransactions.Batch(ANA, null, Origin.AGGREGATOR, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IngestTransactions.Batch(ANA, CONEXAO, Origin.OFX, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IngestTransactions.Batch(ANA, null, Origin.MANUAL, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new IngestTransactions.Batch(ANA, CONEXAO, Origin.AGGREGATOR, muitos.subList(0, 500)).items())
                .hasSize(500);
    }

    @Test
    void nao_deve_mostrar_valor_nem_texto_no_que_se_imprime() {
        // prova: log e exceção · mata: toString do record
        Item item = new Item("test-1", MENOR, Money.of("1234.56", "BRL"), IngestTransactions.Direction.DEBIT,
                Status.POSTED, ONTEM, "test-descricao-reservada", "test-loja-reservada");

        assertThat(item + " " + new IngestTransactions.Batch(ANA, CONEXAO, Origin.AGGREGATOR, List.of(item)))
                .doesNotContain("1234", "reservada");
    }

    // ---- texto --------------------------------------------------------------------------------------------------

    @Test
    void deve_limpar_e_cortar_o_texto_do_provedor() {
        // prova: a mesma regra do extrato · mata: texto de 150; par partido; controle gravado; nulo no NOT NULL
        doBanco(new Item("test-longa", MENOR, Money.of("1.00", "BRL"), IngestTransactions.Direction.DEBIT,
                        Status.POSTED, ONTEM, "a".repeat(150), "  "),
                new Item("test-par", MENOR, Money.of("2.00", "BRL"), IngestTransactions.Direction.DEBIT,
                        Status.POSTED, ONTEM, "a".repeat(99) + "\uD83D\uDE00" + "b", null),
                new Item("test-suja", MENOR, Money.of("3.00", "BRL"), IngestTransactions.Direction.DEBIT,
                        Status.POSTED, ONTEM, " Teste\u0000\u202e\n\tLoja ", "Teste\u0007Loja"),
                new Item("test-vazia", MENOR, Money.of("4.00", "BRL"), IngestTransactions.Direction.DEBIT,
                        Status.POSTED, ONTEM, null, null));

        assertThat(linha("test-longa").description()).isEqualTo("a".repeat(100));
        assertThat(linha("test-longa").merchantName()).isNull();
        assertThat(linha("test-par").description()).isEqualTo("a".repeat(99));
        assertThat(linha("test-suja").description()).isEqualTo("Teste Loja");
        assertThat(linha("test-suja").merchantName()).isEqualTo("Teste Loja");
        assertThat(linha("test-vazia").description()).isEqualTo("Sem nome no extrato");
    }

    // ---- suspeita entre origens (D6) ----------------------------------------------------------------------------

    @Test
    void deve_marcar_a_parecida_com_a_manual_e_somar_as_duas() {
        // prova: D6, com caixa, acento e espaço diferentes · mata: descartar a importada; comparar o texto cru;
        // fora do saldo
        Transaction digitada = manual("30.00", ONTEM.minusSeconds(3600), "teste   PADARÍA");

        Report r = doBanco(saida("test-1", "30.00"));

        assertThat(r).isEqualTo(new Report(1, 0, 0, 1, 0));
        assertThat(livro.suspeitas).containsExactly(java.util.Map.entry(linha("test-1").id(), digitada.id()));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-60.00");
    }

    @ParameterizedTest
    @CsvSource({
        // o dia é o de São Paulo: 02:59Z do dia 4 ainda é dia 3; 03:00Z já é dia 4
        "30.00, 2026-03-04T02:59:59Z, Teste Padaria, true", "30.00, 2026-03-03T03:00:00Z, Teste Padaria, true",
        "30.00, 2026-03-04T03:00:00Z, Teste Padaria, false", "30.00, 2026-03-03T02:59:59Z, Teste Padaria, false",
        "30.01, 2026-03-03T15:00:00Z, Teste Padaria, false", "30.00, 2026-03-03T15:00:00Z, Teste Padaria 2, false"})
    void deve_comparar_por_dia_no_fuso_valor_e_texto(String valor, Instant quando, String texto, boolean suspeita) {
        // prova: cada critério · mata: dia em UTC; sem o valor; sem o texto
        manual(valor, quando, texto);

        assertThat(doBanco(saida("test-1", "30.00")).suspected()).isEqualTo(suspeita ? 1 : 0);
    }

    @Test
    void nao_deve_comparar_com_outro_sentido_outra_conta_nem_apagada() {
        // prova: os demais critérios · mata: sem o sentido; sem a conta; candidata excluída
        livro.semear(existente(MENOR, "30.00", Direction.CREDIT, ONTEM, "Teste Padaria", Origin.MANUAL,
                Status.POSTED), null, null, false);
        livro.semear(existente(MAIOR, "30.00", Direction.DEBIT, ONTEM, "Teste Padaria", Origin.MANUAL,
                Status.POSTED), null, null, false);
        livro.semear(existente(MENOR, "30.00", Direction.DEBIT, ONTEM, "Teste Padaria", Origin.MANUAL,
                Status.POSTED), null, null, true);

        assertThat(doBanco(saida("test-1", "30.00")).suspected()).isZero();
    }

    @Test
    void deve_marcar_uma_so_quando_ha_uma_manual_e_duas_iguais_do_banco() {
        // prova: uma candidata vale por uma suspeita, no mesmo lote e no seguinte · mata: marcar os dois cafés
        manual("30.00", ONTEM, "Teste Padaria");

        assertThat(doBanco(saida("test-1", "30.00"), saida("test-2", "30.00")).suspected()).isEqualTo(1);
        assertThat(doBanco(saida("test-3", "30.00")).suspected()).isZero();
        assertThat(livro.linhas).hasSize(4);
    }

    @Test
    void nao_deve_comparar_dentro_da_mesma_conexao_nem_do_mesmo_formato() {
        // prova: nunca dentro da mesma origem · mata: dois cafés do banco marcados; o segundo arquivo todo suspeito
        assertThat(doBanco(saida("test-1", "30.00"), saida("test-2", "30.00")).suspected()).isZero();
        doArquivo(Origin.OFX, noArquivo("test-3", "30.00", "Teste Padaria"));

        assertThat(doArquivo(Origin.OFX, noArquivo("test-4", "30.00", "Teste Padaria")).suspected()).isZero();
        assertThat(doArquivo(Origin.CSV, noArquivo("test-5", "30.00", "Teste Padaria")).suspected()).isEqualTo(1);
    }

    // ---- conta adotada (5.2) ------------------------------------------------------------------------------------

    private Transaction daConexaoAntiga(String id, boolean excluida) {
        return livro.semear(existente(MENOR, "30.00", Direction.DEBIT, ONTEM.minusSeconds(3600), "Teste Padaria",
                Origin.AGGREGATOR, Status.POSTED), CONEXAO_ANTIGA, id, excluida);
    }

    @Test
    void deve_passar_a_linha_da_conexao_encerrada_para_a_nova() {
        // prova: é a mesma transação · mata: linha nova (gasto em dobro); só suspeita; saldo de novo; evento
        Transaction antiga = daConexaoAntiga("test-velho", false);

        Report r = doBanco(saida("test-novo", "30.00"));

        assertThat(r).isEqualTo(new Report(0, 1, 0, 0, 0));
        assertThat(livro.linhas).hasSize(1);
        assertThat(livro.unica("test-novo").transaction().id()).isEqualTo(antiga.id());
        assertThat(livro.unica("test-novo").connectionId()).isEqualTo(CONEXAO);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("-30.00");
        assertThat(livro.eventos).isEmpty();
    }

    @Test
    void nao_deve_reviver_pela_conexao_nova_o_que_a_pessoa_apagou() {
        // prova: «apagada não volta» vale depois de reconectar · mata: adoção que só olha as vivas
        daConexaoAntiga("test-velho", true);

        assertThat(doBanco(saida("test-novo", "30.00"))).isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(livro.linhas).hasSize(1);
        assertThat(livro.unica("test-novo").deleted()).isTrue();
        assertThat(livro.unica("test-novo").connectionId()).isEqualTo(CONEXAO);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("0");
    }

    @Test
    void deve_adotar_uma_linha_antiga_por_transacao_nova() {
        // prova: uma por uma · mata: as duas novas caindo na mesma antiga; a terceira adotando de novo
        daConexaoAntiga("test-velho-1", false);
        daConexaoAntiga("test-velho-2", false);

        Report r = doBanco(saida("test-1", "30.00"), saida("test-2", "30.00"), saida("test-3", "30.00"));

        assertThat(r).isEqualTo(new Report(1, 2, 0, 0, 0));
        assertThat(livro.linhas).hasSize(3);
    }

    @Test
    void deve_adotar_a_linha_viva_antes_da_excluida_igual() {
        // prova: a apagada não toma o lugar da que a pessoa ainda vê · mata: escolher só pelo id
        Transaction apagada = livro.semear(comId(1), CONEXAO_ANTIGA, "test-velho-apagado", true);
        Transaction viva = livro.semear(comId(2), CONEXAO_ANTIGA, "test-velho-vivo", false);

        assertThat(doBanco(saida("test-novo", "30.00"))).isEqualTo(new Report(0, 1, 0, 0, 0));

        assertThat(linha("test-novo").id()).isEqualTo(viva.id());
        assertThat(livro.unica("test-velho-apagado").transaction().id()).isEqualTo(apagada.id());
    }

    private static Transaction comId(int n) {
        return new Transaction(new UUID(0, n), MENOR, Money.of("30.00", "BRL"), Direction.DEBIT, Status.POSTED, ONTEM,
                "Teste Padaria", null, null, CategorySource.NONE, Origin.AGGREGATOR, null, false, AGORA, 0, List.of(),
                null, null, null);
    }

    @Test
    void nao_deve_adotar_segunda_linha_quando_outro_pedido_adotou_o_mesmo_id() {
        // prova: antes de adotar, procura de novo a chave do item · mata: adotar sem reler (o id novo em duas linhas,
        // que no banco é violação do único e desfaz o lote)
        livro.semear(comId(1), CONEXAO_ANTIGA, "test-velho-1", false);
        livro.semear(comId(2), CONEXAO_ANTIGA, "test-velho-2", false);
        livro.antesDeLerParecidas = () -> {
            Stored s = livro.unica("test-velho-1");
            livro.linhas.put(s.transaction().id(),
                    new Stored(s.transaction(), CONEXAO, "test-novo", false, false));
        };

        assertThat(doBanco(saida("test-novo", "30.00"))).isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(livro.unica("test-velho-2").connectionId()).isEqualTo(CONEXAO_ANTIGA);
        assertThat(livro.unica("test-novo").transaction().id()).isEqualTo(new UUID(0, 1));
    }

    @Test
    void deve_ler_de_novo_quando_a_candidata_muda_antes_da_adocao() {
        // prova: a versão da candidata é a do WHERE · mata: desistir da adoção (gasto em dobro); insistir com a lista
        // velha (laço sem fim)
        livro.semear(comId(1), CONEXAO_ANTIGA, "test-velho", false);
        livro.antesDeMudar = () -> {
            Stored s = livro.unica("test-velho");
            Transaction t = s.transaction();
            livro.linhas.put(t.id(), new Stored(new Transaction(t.id(), t.accountId(), t.amount(), t.direction(),
                    t.status(), t.bookedAt(), t.description(), null, null, CategorySource.NONE, t.origin(),
                    "test-nota", false, t.createdAt(), 1, List.of(), null, null, null), CONEXAO_ANTIGA, "test-velho",
                    false, false));
        };

        Report r = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10),
                () -> doBanco(saida("test-novo", "30.00")));

        assertThat(r).isEqualTo(new Report(0, 1, 0, 0, 0));
        assertThat(livro.linhas).hasSize(1);
        assertThat(linha("test-novo").notes()).isEqualTo("test-nota");
    }

    @Test
    void deve_procurar_o_id_de_novo_quando_a_adocao_perde_a_corrida() {
        // prova: depois da escrita que falha, a chave do item é lida outra vez · mata: reler só as parecidas (adota a
        // segunda igual com o mesmo id novo)
        livro.semear(comId(1), CONEXAO_ANTIGA, "test-velho-1", false);
        livro.semear(comId(2), CONEXAO_ANTIGA, "test-velho-2", false);
        livro.antesDeMudar = () -> {
            Transaction t = comId(1);
            Transaction adotada = new Transaction(t.id(), t.accountId(), t.amount(), t.direction(), t.status(),
                    t.bookedAt(), t.description(), null, null, CategorySource.NONE, t.origin(), null, false,
                    t.createdAt(), 1, List.of(), null, null, null);
            livro.linhas.put(t.id(), new Stored(adotada, CONEXAO, "test-novo", false, false));
        };

        assertThat(doBanco(saida("test-novo", "30.00"))).isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(livro.unica("test-velho-2").connectionId()).isEqualTo(CONEXAO_ANTIGA);
        assertThat(livro.unica("test-novo").transaction().id()).isEqualTo(new UUID(0, 1));
    }

    // ---- ordem e corrida ----------------------------------------------------------------------------------------

    @Test
    void deve_categorizar_tudo_antes_de_travar_e_gravar_e_mover_em_ordem() {
        // prova: 5.1 regra 5 · mata: categorizar item a item; inserir na ordem do lote; mover por linha ou fora da
        // ordem de id
        doBanco(item("test-b", MAIOR, "1.00", IngestTransactions.Direction.DEBIT, Status.POSTED, ONTEM, "Teste"),
                saida("test-c", "2.00"), saida("test-a", "3.00"));

        int ultimoMotor = livro.passos.lastIndexOf("motor");
        int primeiraLinha = livro.passos.indexOf("trava") < 0 ? Integer.MAX_VALUE : livro.passos.indexOf("trava");
        assertThat(ultimoMotor).isLessThan(primeiraLinha);
        assertThat(livro.passos).filteredOn(p -> p.startsWith("linha:"))
                .containsExactly("linha:test-a", "linha:test-b", "linha:test-c");
        assertThat(livro.passos).filteredOn(p -> p.startsWith("saldo:"))
                .containsExactly("saldo:" + MENOR, "saldo:" + MAIOR);
        assertThat(livro.passos.indexOf("saldo:" + MENOR)).isGreaterThan(livro.passos.lastIndexOf("linha:test-c"));
    }

    @Test
    void deve_travar_a_conta_mesmo_sem_nada_a_somar() {
        // prova: a pendente nova confere que a conta vive · mata: não mover zero
        doBanco(pendente("test-1", "5.00"));

        assertThat(livro.passos).contains("saldo:" + MENOR);
    }

    @Test
    void deve_desfazer_o_lote_quando_a_conta_some_no_meio() {
        // prova: exclusão da conta entre a leitura e o saldo · mata: linha em conta excluída; lote pela metade
        livro.contaSumida = MAIOR;

        assertThatThrownBy(() -> doBanco(saida("test-1", "1.00"),
                item("test-2", MAIOR, "1.00", IngestTransactions.Direction.DEBIT, Status.POSTED, ONTEM, "Teste")))
                .isInstanceOf(ConflitoException.class);

        assertThat(livro.linhas).isEmpty();
        assertThat(livro.eventos).isEmpty();
    }

    @Test
    void deve_tratar_como_existente_a_que_outro_pedido_inseriu_primeiro() {
        // prova: o insert que não grava · mata: contar como nova; somar e publicar o que o outro já fez
        livro.antesDeInserir = nova -> {
            livro.antesDeInserir = n -> { };
            livro.linhas.put(nova.transaction().id(), nova);
        };

        assertThat(doBanco(saida("test-1", "1.00"))).isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("0");
        assertThat(livro.eventos).isEmpty();
    }
}
