package com.fintrack.transactions;

import static com.fintrack.transactions.ApoioDaIngestao.QUANDO;
import static com.fintrack.transactions.ApoioDaIngestao.doArquivo;
import static com.fintrack.transactions.ApoioDaIngestao.doBanco;
import static com.fintrack.transactions.ApoioDaIngestao.item;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.accounts.application.port.in.BankAccount;
import com.fintrack.accounts.application.port.in.LinkBankAccounts;
import com.fintrack.accounts.application.port.in.LinkBankAccountsCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.IngestTransactions.Report;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transaction.Status;
import com.fintrack.transactions.application.port.out.TransactionStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0066: a ingestão contra o Postgres. Cada caso cria a sua pessoa. */
@IntegrationTest
@Tag("seguranca")
class IngestaoIT {

    @Autowired
    IngestTransactions ingestao;

    @Autowired
    TransactionStore transacoes;

    @Autowired
    LinkBankAccounts ligar;

    @Autowired
    DeleteCategory excluirCategoria;

    @Autowired
    PlatformTransactionManager gerente;

    @Autowired
    JdbcTemplate jdbc;

    private ApoioDaIngestao apoio;
    private UUID dono;
    private UUID conexao;
    private UUID conta;

    @BeforeEach
    void semear() {
        apoio = new ApoioDaIngestao(jdbc);
        dono = apoio.pessoa();
        conexao = apoio.conexao(dono);
        conta = apoio.conta(dono, conexao);
    }

    @Test
    void deve_gravar_uma_vez_com_origem_conexao_categoria_saldo_e_evento() {
        // prova: o caminho no banco, com a regra de verdade · mata: coluna trocada; motor não ligado; sem outbox;
        // segunda entrega duplicando
        UUID categoria = UUID.randomUUID();
        jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) values "
                + "(?, ?, 'Teste Pães', 'EXPENSE', now(), now(), 0)", categoria, dono);
        jdbc.update("insert into category_rules (id, user_id, category_id, match_field, match_type, pattern, priority, "
                + "source, hit_count, created_at, updated_at, version) values (?, ?, ?, 'DESCRIPTION', 'CONTAINS', "
                + "'padaria', 100, 'USER', 0, now(), now(), 0)", UUID.randomUUID(), dono, categoria);
        IngestTransactions.Batch lote = doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED),
                item("test-2", conta, "5.00", Status.PENDING));

        assertThat(ingestao.ingest(lote)).isEqualTo(new Report(2, 0, 0, 0, 0));
        assertThat(ingestao.ingest(lote)).isEqualTo(new Report(0, 0, 2, 0, 0));

        assertThat(apoio.linhas(dono)).hasSize(2);
        assertThat(apoio.linhas(dono).get(0)).containsEntry("valor", "30.0000").containsEntry("status", "POSTED")
                .containsEntry("origin", "AGGREGATOR").containsEntry("bank_connection_id", conexao)
                .containsEntry("external_id", "test-1").containsEntry("category_id", categoria)
                .containsEntry("category_source", "RULE").containsEntry("created_by", dono)
                .containsEntry("version", 0L);
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-30");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
        assertThat(apoio.eventos(dono)).isEqualTo(2);
        assertThat(transacoes.find(dono, apoio.id(dono, "test-1")).orElseThrow().origin())
                .isEqualTo(Transaction.Origin.AGGREGATOR);
    }

    @Test
    void deve_usar_a_chave_por_conta_no_arquivo() {
        // prova: (conta, id externo) sem conexão · mata: chave só pelo id externo; chave por pessoa
        UUID uma = apoio.conta(dono, null);
        UUID outra = apoio.conta(dono, null);

        assertThat(ingestao.ingest(doArquivo(dono, item("test-1", uma, "30.00", Status.POSTED))).created()).isOne();
        assertThat(ingestao.ingest(doArquivo(dono, item("test-1", outra, "30.00", Status.POSTED))).created()).isOne();
        assertThat(ingestao.ingest(doArquivo(dono, item("test-1", uma, "30.00", Status.POSTED))).unchanged()).isOne();
        // G12: o mesmo código com outro valor é recusado, e a linha fica
        assertThat(ingestao.ingest(doArquivo(dono, item("test-1", uma, "99.00", Status.POSTED))).refused()).isOne();

        assertThat(apoio.saldo(uma)).isEqualByComparingTo("-30");
        assertThat(apoio.saldo(outra)).isEqualByComparingTo("-30");
        assertThat(apoio.linhas(dono)).extracting(l -> l.get("origin")).containsExactly("OFX", "OFX");
    }

    @Test
    void nao_deve_trazer_de_volta_o_que_a_pessoa_apagou() {
        // prova: a busca pela chave vê as excluídas · mata: «deleted_at is null» na busca; insert que colide com 500
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "5.00", Status.PENDING)));
        transacoes.softDelete(dono, apoio.id(dono, "test-1"), Instant.now());

        assertThat(ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "5.00", Status.POSTED))))
                .isEqualTo(new Report(0, 0, 1, 0, 0));

        assertThat(apoio.linhas(dono)).hasSize(1);
        assertThat(apoio.linhas(dono).get(0).get("deleted_at")).isNotNull();
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("0");
    }

    @Test
    void deve_passar_para_a_conexao_nova_a_linha_da_conta_adotada() {
        // prova: 5.2 no banco · mata: update sem trocar a conexão ou o id; gasto em dobro
        ingestao.ingest(doBanco(dono, conexao, item("test-velho", conta, "30.00", Status.POSTED),
                item("test-apagado", conta, "40.00", Status.POSTED)));
        UUID antiga = apoio.id(dono, "test-velho");
        transacoes.softDelete(dono, apoio.id(dono, "test-apagado"), Instant.now());
        jdbc.update("update accounts set balance = balance + 40 where id = ?", conta);
        UUID nova = apoio.conexao(dono);
        jdbc.update("update accounts set bank_connection_id = ? where id = ?", nova, conta);

        Report r = ingestao.ingest(doBanco(dono, nova, item("test-novo", conta, "30.00", Status.POSTED),
                item("test-novo-apagado", conta, "40.00", Status.POSTED)));

        assertThat(r).isEqualTo(new Report(0, 1, 1, 0, 0));
        assertThat(apoio.linhas(dono)).hasSize(2);
        assertThat(apoio.id(dono, "test-novo")).isEqualTo(antiga);
        assertThat(apoio.linhas(dono)).extracting(l -> l.get("bank_connection_id")).containsOnly(nova);
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-30");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
    }

    @Test
    void deve_guardar_de_qual_ela_parece_repetida_uma_vez_so() {
        // prova: duplicate_of_id e a candidata já usada, no banco · mata: coluna não gravada; «já suspeita» não lida
        UUID manual = UUID.randomUUID();
        jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                + "booked_at, description, category_source, origin, international, created_at, updated_at, version) "
                + "values (?, ?, ?, 30, 'BRL', 'DEBIT', 'POSTED', '2026-01-10T13:00:00Z', 'teste  PADARIA', 'NONE', "
                + "'MANUAL', false, now(), now(), 0)", manual, dono, conta);

        assertThat(ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED))).suspected())
                .isOne();
        assertThat(ingestao.ingest(doBanco(dono, conexao, item("test-2", conta, "30.00", Status.POSTED))).suspected())
                .isZero();

        assertThat(apoio.linhas(dono)).filteredOn(l -> l.get("duplicate_of_id") != null).singleElement()
                .satisfies(l -> assertThat(l).containsEntry("external_id", "test-1")
                        .containsEntry("duplicate_of_id", manual));
    }

    @Test
    void deve_retirar_com_marca_propria_e_devolver_quando_volta() {
        // prova: withdraw no SQL · mata: sem withdrawn_at; retirar de outra conexão ou a efetivada; não limpar na volta
        UUID outraConexao = apoio.conexao(dono);
        UUID outraConta = apoio.conta(dono, outraConexao);
        ingestao.ingest(doBanco(dono, outraConexao, item("test-alheia", outraConta, "1.00", Status.PENDING)));
        ingestao.ingest(doBanco(dono, conexao, item("test-some", conta, "5.00", Status.PENDING),
                item("test-fica", conta, "6.00", Status.PENDING), item("test-efetivada", conta, "7.00", Status.POSTED)));
        IngestTransactions.Window janela = new IngestTransactions.Window(dono, conexao, QUANDO.minusSeconds(60),
                Set.of("test-fica"));

        assertThat(ingestao.withdraw(janela)).isOne();
        assertThat(ingestao.withdraw(janela)).isZero();

        assertThat(apoio.linhas(dono)).filteredOn(l -> l.get("withdrawn_at") != null).singleElement()
                .satisfies(l -> {
                    assertThat(l).containsEntry("external_id", "test-some");
                    assertThat(l.get("deleted_at")).isNotNull();
                });
        assertThat(apoio.linhas(dono)).filteredOn(l -> l.get("deleted_at") != null).hasSize(1);

        assertThat(ingestao.ingest(doBanco(dono, conexao, item("test-some", conta, "5.00", Status.POSTED)))
                .updated()).isOne();
        assertThat(apoio.linhas(dono)).allSatisfy(l -> {
            assertThat(l.get("deleted_at")).isNull();
            assertThat(l.get("withdrawn_at")).isNull();
        });
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-12");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
    }

    private IngestTransactions.Window tudo(UUID quem, UUID qual) {
        // «de since em diante»: a do próprio instante entra
        return new IngestTransactions.Window(quem, qual, QUANDO, Set.of());
    }

    @Test
    void deve_retirar_tudo_so_da_conexao_de_quem_pede_quando_nada_foi_visto() {
        // prova: isolamento e `seen` vazio · mata: sem o dono no SQL; sem a conexão; lista vazia que não retira nada
        UUID intruso = apoio.pessoa();
        UUID segunda = apoio.conexao(dono);
        ingestao.ingest(doBanco(dono, segunda, item("test-segunda", apoio.conta(dono, segunda), "1.00",
                Status.PENDING)));
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "5.00", Status.PENDING)));

        assertThat(ingestao.withdraw(tudo(intruso, conexao))).isZero();
        assertThat(apoio.linhas(dono)).extracting(l -> l.get("deleted_at")).containsOnlyNulls();
        assertThat(ingestao.withdraw(tudo(dono, conexao))).isOne();
        assertThat(apoio.linhas(dono)).filteredOn(l -> l.get("withdrawn_at") != null).singleElement()
                .satisfies(l -> assertThat(l).containsEntry("external_id", "test-1"));
    }

    @Test
    void nao_deve_devolver_com_a_categoria_excluida_a_que_estava_retirada() {
        // prova: regra 7 com a exclusão de categoria: a retirada volta, então a categoria também tem de soltá-la ·
        // mata: a exclusão que só solta as linhas com `deleted_at` nulo
        UUID categoria = UUID.randomUUID();
        jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) values "
                + "(?, ?, 'Teste Some', 'EXPENSE', now(), now(), 0)", categoria, dono);
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "5.00", Status.PENDING)));
        jdbc.update("update transactions set category_id = ?, category_source = 'USER' where user_id = ?", categoria,
                dono);
        ingestao.withdraw(tudo(dono, conexao));
        excluirCategoria.delete(new DeleteCategory.Command(dono, categoria, "203.0.113.7"));

        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "5.00", Status.POSTED)));

        assertThat(apoio.linhas(dono)).singleElement().satisfies(l -> {
            assertThat(l.get("deleted_at")).isNull();
            assertThat(l.get("category_id")).isNull();
            assertThat(l).containsEntry("category_source", "NONE");
        });
    }

    @Test
    void nao_deve_deixar_duas_suspeitas_da_mesma_linha_quando_a_retirada_volta() {
        // prova: regra 9, uma linha participa de uma suspeita só, também depois de retirar e devolver · mata: a
        // retirada contada como se nunca fosse voltar
        UUID manual = UUID.randomUUID();
        jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                + "booked_at, description, category_source, origin, international, created_at, updated_at, version) "
                + "values (?, ?, ?, 30, 'BRL', 'DEBIT', 'POSTED', '2026-01-10T13:00:00Z', 'Teste Padaria', 'NONE', "
                + "'MANUAL', false, now(), now(), 0)", manual, dono, conta);
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.PENDING)));
        ingestao.withdraw(tudo(dono, conexao));
        ingestao.ingest(doBanco(dono, conexao, item("test-2", conta, "30.00", Status.PENDING)));

        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED)));

        assertThat(apoio.linhas(dono)).filteredOn(l -> manual.equals(l.get("duplicate_of_id"))
                && l.get("deleted_at") == null).hasSizeLessThanOrEqualTo(1);
    }

    private UUID manualDePadaria() {
        UUID manual = UUID.randomUUID();
        jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                + "booked_at, description, category_source, origin, international, created_at, updated_at, version) "
                + "values (?, ?, ?, 30, 'BRL', 'DEBIT', 'POSTED', '2026-01-10T13:00:00Z', 'Teste Padaria', 'NONE', "
                + "'MANUAL', false, now(), now(), 0)", manual, dono, conta);
        return manual;
    }

    private Object apontaPara(String idExterno) {
        return jdbc.queryForObject("select duplicate_of_id from transactions where user_id = ? and external_id = ?",
                UUID.class, dono, idExterno);
    }

    @Test
    void deve_manter_o_apontamento_da_que_volta_quando_ninguem_vivo_aponta() {
        // prova: regra 9, só a segunda suspeita viva tira o apontamento · mata: apagar sempre na volta; contar quem
        // aponta e a pessoa apagou
        UUID manual = manualDePadaria();
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.PENDING)));
        ingestao.withdraw(tudo(dono, conexao));
        ingestao.ingest(doBanco(dono, conexao, item("test-2", conta, "30.00", Status.PENDING)));
        assertThat(apontaPara("test-2")).isEqualTo(manual);
        transacoes.softDelete(dono, apoio.id(dono, "test-2"), Instant.now());

        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED)));

        assertThat(apontaPara("test-1")).isEqualTo(manual);
    }

    @Test
    void nao_deve_tirar_o_apontamento_numa_atualizacao_comum() {
        // prova: só quem volta perde o apontamento; o par duplo, que dois lotes concorrentes podem gravar, fica para a
        // pessoa resolver · mata: o `case` sem `deleted_at is not null`
        UUID manual = manualDePadaria();
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.PENDING),
                item("test-2", conta, "30.00", Status.PENDING)));
        jdbc.update("update transactions set duplicate_of_id = ? where user_id = ? and external_id = 'test-2'",
                manual, dono);

        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED)));

        assertThat(apontaPara("test-1")).isEqualTo(manual);
        assertThat(apontaPara("test-2")).isEqualTo(manual);
    }

    @Test
    void nao_deve_apontar_duas_para_a_mesma_quando_a_retirada_volta_no_meio_do_lote() {
        // prova: regra 9 dentro de um lote só: as parecidas lidas antes da volta dizem que a manual está livre · mata:
        // guardar as parecidas depois de devolver uma linha
        UUID manual = manualDePadaria();
        ingestao.ingest(doBanco(dono, conexao, item("test-b", conta, "30.00", Status.PENDING)));
        ingestao.withdraw(tudo(dono, conexao));
        IngestTransactions.Item outroTexto = new IngestTransactions.Item("test-a", conta, Money.of("30.00", "BRL"),
                IngestTransactions.Direction.DEBIT, Status.POSTED, QUANDO, "Teste Outra", null);

        ingestao.ingest(doBanco(dono, conexao, outroTexto, item("test-b", conta, "30.00", Status.POSTED),
                item("test-c", conta, "30.00", Status.POSTED)));

        assertThat(apoio.linhas(dono)).filteredOn(l -> manual.equals(l.get("duplicate_of_id"))
                && l.get("deleted_at") == null).hasSize(1);
    }

    @Test
    void deve_adotar_a_retirada_e_seguir_com_os_outros_itens_do_mesmo_grupo() {
        // prova: a adoção que devolve uma retirada descarta as parecidas no meio do lote, e os itens seguintes leem de
        // novo · mata: `get(grupo).remove` na lista descartada (NullPointerException); não descartar (a última apontaria
        // para a manual que a devolvida já aponta)
        UUID manual = manualDePadaria();
        ingestao.ingest(doBanco(dono, conexao, item("test-retirada", conta, "30.00", Status.PENDING)));
        ingestao.ingest(doBanco(dono, conexao, item("test-viva", conta, "30.00", Status.POSTED)));
        ingestao.withdraw(tudo(dono, conexao));
        UUID retirada = apoio.id(dono, "test-retirada");
        UUID viva = apoio.id(dono, "test-viva");
        UUID nova = apoio.conexao(dono);
        jdbc.update("update accounts set bank_connection_id = ? where id = ?", nova, conta);
        IngestTransactions.Item outroTexto = new IngestTransactions.Item("test-a", conta, Money.of("30.00", "BRL"),
                IngestTransactions.Direction.DEBIT, Status.POSTED, QUANDO, "Teste Outra", null);

        Report r = ingestao.ingest(doBanco(dono, nova, outroTexto, item("test-b", conta, "30.00", Status.POSTED),
                item("test-c", conta, "30.00", Status.POSTED), item("test-d", conta, "30.00", Status.POSTED)));

        assertThat(r).isEqualTo(new Report(2, 2, 0, 0, 0));
        assertThat(apoio.id(dono, "test-b")).isEqualTo(viva);
        assertThat(apoio.id(dono, "test-c")).isEqualTo(retirada);
        assertThat(apontaPara("test-c")).isEqualTo(manual);
        assertThat(apontaPara("test-d")).isNull();
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-120");
    }

    @Test
    void nao_deve_mexer_na_categoria_da_que_a_pessoa_apagou() {
        // prova: a exclusão de categoria alcança a retirada, e não a apagada pela pessoa · mata: soltar toda linha
        UUID categoria = UUID.randomUUID();
        jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) values "
                + "(?, ?, 'Teste Fica', 'EXPENSE', now(), now(), 0)", categoria, dono);
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "5.00", Status.PENDING)));
        jdbc.update("update transactions set category_id = ?, category_source = 'USER' where user_id = ?", categoria,
                dono);
        transacoes.softDelete(dono, apoio.id(dono, "test-1"), Instant.now());

        excluirCategoria.delete(new DeleteCategory.Command(dono, categoria, "203.0.113.7"));

        assertThat(apoio.linhas(dono)).singleElement()
                .satisfies(l -> assertThat(l).containsEntry("category_id", categoria));
    }

    @Test
    void deve_guardar_o_par_de_surrogates_e_retirar_apesar_do_id_solto_na_lista() {
        // prova: o id com emoji volta igual do banco, e o solto, que a ingestão recusa, não derruba a retirada ·
        // mata: surrogate sem par aceito
        IngestTransactions.Batch lote = doBanco(dono, conexao, item("test-\uD83D\uDE00", conta, "1.00",
                Status.PENDING), item("test-\uD800", conta, "2.00", Status.PENDING));

        assertThat(ingestao.ingest(lote)).isEqualTo(new Report(1, 0, 0, 0, 1));
        assertThat(ingestao.ingest(lote)).isEqualTo(new Report(0, 0, 1, 0, 1));
        assertThat(ingestao.withdraw(new IngestTransactions.Window(dono, conexao, QUANDO, Set.of("test-\uD800"))))
                .isOne();
    }

    @Test
    void deve_manter_o_saldo_igual_as_efetivadas_em_cada_passo() {
        // prova: criar, atualizar, inverter, retirar, devolver e adotar · mata: saldo pelo valor inteiro; volta que
        // soma a diferença; adoção que soma de novo
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "10.00", Status.PENDING),
                item("test-2", conta, "20.00", Status.POSTED)));
        fecha("-20");
        ingestao.ingest(doBanco(dono, conexao, item("test-2", conta, "25.00", Status.POSTED)));
        fecha("-25");
        ingestao.ingest(doBanco(dono, conexao, new IngestTransactions.Item("test-2", conta, Money.of("25.00", "BRL"),
                IngestTransactions.Direction.CREDIT, Status.POSTED, QUANDO, "Teste Padaria", null)));
        fecha("25");
        ingestao.withdraw(tudo(dono, conexao));
        fecha("25");
        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "11.00", Status.POSTED)));
        fecha("14");
        UUID nova = apoio.conexao(dono);
        jdbc.update("update accounts set bank_connection_id = ? where id = ?", nova, conta);
        assertThat(ingestao.ingest(doBanco(dono, nova, item("test-novo", conta, "11.00", Status.PENDING))))
                .isEqualTo(new Report(0, 1, 0, 0, 0));
        fecha("14");
        assertThat(apoio.linhas(dono)).hasSize(2);
    }

    private void fecha(String saldo) {
        assertThat(apoio.saldo(conta)).isEqualByComparingTo(saldo);
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
    }

    @Test
    void nao_deve_deixar_o_job_listar_nem_efetivar_a_pendente_do_provedor() {
        // prova: quem efetiva é o banco · mata: `findPending` sem o filtro; `post` sem o filtro
        ingestao.ingest(doBanco(dono, conexao, new IngestTransactions.Item("test-1", conta, Money.of("5.00", "BRL"),
                IngestTransactions.Direction.DEBIT, Status.PENDING, Instant.parse("1901-01-02T12:00:00Z"), "Teste",
                null)));
        UUID id = apoio.id(dono, "test-1");
        UUID manual = UUID.randomUUID();
        jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                + "booked_at, description, category_source, origin, international, created_at, updated_at, version) "
                + "values (?, ?, ?, 1, 'BRL', 'DEBIT', 'PENDING', '1901-01-02T12:00:00Z', 'Teste', 'NONE', 'MANUAL', "
                + "false, now(), now(), 0)", manual, dono, conta);
        Instant corte = Instant.parse("1902-01-01T00:00:00Z");
        try {
            assertThat(transacoes.findPending(corte, null, 100)).extracting(TransactionStore.Pending::id)
                    .contains(manual).doesNotContain(id);
            assertThat(transacoes.post(dono, id, corte, Instant.now())).isEmpty();
        } finally {
            // a manual antiga não fica para o job de outro teste
            jdbc.update("update transactions set deleted_at = now() where id = ?", manual);
        }
        assertThat(apoio.linhas(dono)).extracting(l -> l.get("status")).containsOnly("PENDING");
    }

    @Test
    void deve_entrar_na_transacao_de_quem_chama() {
        // prova: a M-0067 trava a conexão e grava na mesma transação (5.1) · mata: REQUIRES_NEW; commit por item
        new TransactionTemplate(gerente).executeWithoutResult(status -> {
            ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED)));
            status.setRollbackOnly();
        });

        assertThat(apoio.linhas(dono)).isEmpty();
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("0");
        assertThat(apoio.eventos(dono)).isZero();
    }

    @Test
    void deve_fechar_com_o_saldo_do_banco_quando_ele_e_informado_depois() {
        // prova: a ingestão move e o saldo informado absorve (M-0065) · mata: a ingestão não mover; mexer na abertura
        BankAccount externa = new BankAccount("test-conta-" + conta, AccountType.CHECKING, "Teste", null,
                new CurrencyCode("BRL"), Money.of("500.00", "BRL"));
        LinkBankAccountsCommand informar = new LinkBankAccountsCommand(dono, conexao, null, List.of(externa));
        ligar.link(informar);

        ingestao.ingest(doBanco(dono, conexao, item("test-1", conta, "30.00", Status.POSTED)));
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("470");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
        Map<String, UUID> ids = ligar.link(informar);

        assertThat(ids).containsValue(conta);
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("500");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
    }
}
