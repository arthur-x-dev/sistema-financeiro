package com.fintrack.transactions.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.categories.application.port.in.LockCategory;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0049: o SQL de {@code transactions} direto na porta: o dono, as apagadas e a versão. */
@IntegrationTest
@Tag("seguranca")
class TransacaoNaPortaIT {

    private static final Instant CRIADA = Instant.parse("2026-01-15T12:00:00Z");
    private static final Instant DEPOIS = Instant.parse("2026-03-04T05:06:07Z");
    private static final UUID ALIMENTACAO = UUID.fromString("01940000-0000-7000-8000-000000000001");
    private static final UUID MERCADO = UUID.fromString("01940000-0000-7000-8000-000000000002");

    @Autowired
    TransactionStore transacoes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MoveBalance saldos;

    @Autowired
    LockCategory categorias;

    private record Dono(UUID usuario, UUID conta) {
    }

    private Dono dono() {
        UUID id = UUID.randomUUID();
        UUID conta = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        jdbc.update("insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, "
                + "balance_updated_at, created_at, updated_at, version) values (?, ?, 'CASH', 'Teste', 0, 0, 'BRL', "
                + "now(), now(), now(), 0)", conta, id);
        return new Dono(id, conta);
    }

    private static Transaction nova(Dono dono, UUID categoria) {
        return new Transaction(UUID.randomUUID(), dono.conta(), Money.of("12.34", "BRL"), Direction.DEBIT,
                Transaction.Status.POSTED, CRIADA, "Teste", "Teste Loja", categoria,
                categoria == null ? Transaction.CategorySource.NONE : Transaction.CategorySource.USER,
                Transaction.Origin.MANUAL, "test-nota", true, CRIADA, 0, List.of(), null);
    }

    private Transaction gravada(Dono dono, UUID categoria) {
        Transaction t = nova(dono, categoria);
        transacoes.insert(dono.usuario(), t);
        return t;
    }

    @Test
    void deve_ler_o_que_gravou_so_para_o_dono_e_sumir_com_a_apagada_uma_vez_so() {
        // prova: ida e volta de todo campo, o dono e a exclusão · mata: coluna trocada; select sem user_id; sem
        // deleted_at; exclusão repetida que devolve a linha de novo; exclusão sem dono
        Dono a = dono();
        Dono b = dono();
        Transaction t = gravada(a, ALIMENTACAO);

        assertThat(transacoes.find(a.usuario(), t.id())).contains(t);
        assertThat(transacoes.find(b.usuario(), t.id())).isEmpty();
        assertThat(transacoes.softDelete(b.usuario(), t.id(), DEPOIS)).isEmpty();
        assertThat(transacoes.softDelete(a.usuario(), t.id(), DEPOIS))
                .hasValueSatisfying(apagada -> assertThat(apagada.amount()).isEqualTo(t.amount()));
        assertThat(transacoes.softDelete(a.usuario(), t.id(), DEPOIS)).isEmpty();
        assertThat(transacoes.find(a.usuario(), t.id())).isEmpty();
    }

    private Transaction pernaGravada(Dono dono, UUID grupo, Direction sentido) {
        Transaction t = new Transaction(UUID.randomUUID(), dono.conta(), Money.of("12.34", "BRL"), sentido,
                Transaction.Status.POSTED, CRIADA, "Teste", null, ALIMENTACAO, Transaction.CategorySource.USER,
                Transaction.Origin.MANUAL, null, false, CRIADA, 0, List.of(), grupo);
        transacoes.insert(dono.usuario(), t);
        return t;
    }

    @Test
    void deve_devolver_so_as_pernas_vivas_do_dono_com_o_grupo_tambem_na_exclusao() {
        // prova (M-0054): a porta do par · mata: findTransfer sem user_id, sem deleted_at ou sem o grupo; o returning
        // da exclusão sem transfer_group_id; o grupo fora da gravação ou da leitura
        Dono a = dono();
        Dono b = dono();
        UUID grupo = UUID.randomUUID();
        Transaction debito = pernaGravada(a, grupo, Direction.DEBIT);
        Transaction credito = pernaGravada(a, grupo, Direction.CREDIT);
        // o mesmo grupo noutra pessoa, que o serviço não produz: o filtro do dono é da porta
        Transaction alheia = pernaGravada(b, grupo, Direction.DEBIT);
        pernaGravada(a, UUID.randomUUID(), Direction.DEBIT);
        gravada(a, null);

        assertThat(transacoes.findTransfer(a.usuario(), grupo)).containsExactlyInAnyOrder(debito, credito);
        assertThat(transacoes.findTransfer(b.usuario(), grupo)).containsExactly(alheia);

        assertThat(transacoes.softDelete(a.usuario(), debito.id(), DEPOIS))
                .hasValueSatisfying(apagada -> assertThat(apagada.transferGroupId()).isEqualTo(grupo));
        assertThat(transacoes.findTransfer(a.usuario(), grupo)).containsExactly(credito);
    }

    @Test
    void deve_editar_so_na_versao_esperada_do_dono_e_sem_apagar() {
        // prova: o WHERE da edição · mata: sem version; sem user_id; sem deleted_at; version que não sobe
        Dono a = dono();
        Dono b = dono();
        Transaction t = gravada(a, null);
        Transaction mudada = new Transaction(t.id(), t.accountId(), Money.of("1.00", "BRL"), Direction.CREDIT,
                t.status(), t.bookedAt(), "Teste Nova", null, null, t.categorySource(), t.origin(), null, false,
                t.createdAt(), 0, List.of(), null);

        assertThat(transacoes.update(b.usuario(), mudada, 0, DEPOIS)).isEmpty();
        assertThat(transacoes.update(a.usuario(), mudada, 1, DEPOIS)).isEmpty();
        assertThat(transacoes.update(a.usuario(), mudada, 0, DEPOIS)).hasValueSatisfying(g -> {
            assertThat(g.version()).isEqualTo(1);
            assertThat(g.description()).isEqualTo("Teste Nova");
            assertThat(g.merchantName()).isNull();
            assertThat(transacoes.find(a.usuario(), t.id())).contains(g);
        });
        transacoes.softDelete(a.usuario(), t.id(), DEPOIS);
        assertThat(transacoes.update(a.usuario(), mudada, 2, DEPOIS)).isEmpty();
    }

    @Test
    void deve_gravar_na_edicao_toda_coluna_que_muda() {
        // prova: a resposta do PATCH é o que ficou no banco · mata: coluna fora do SET (conta, data, categoria, origem
        // da categoria, nota ou compra internacional mantidas, sem limpar)
        Dono a = dono();
        UUID outraConta = UUID.randomUUID();
        jdbc.update("insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, "
                + "balance_updated_at, created_at, updated_at, version) values (?, ?, 'CASH', 'Teste', 0, 0, 'BRL', "
                + "now(), now(), now(), 0)", outraConta, a.usuario());
        Transaction t = gravada(a, ALIMENTACAO);
        Transaction trocada = new Transaction(t.id(), outraConta, Money.of("1.00", "BRL"), Direction.CREDIT,
                t.status(), DEPOIS, "Teste Nova", "Teste Outra", MERCADO, Transaction.CategorySource.USER, t.origin(),
                "test-outra-nota", false, t.createdAt(), 1, List.of(), null);
        Transaction limpa = new Transaction(t.id(), outraConta, Money.of("1.00", "BRL"), Direction.CREDIT,
                t.status(), DEPOIS, "Teste Nova", null, null, Transaction.CategorySource.NONE, t.origin(), null, true,
                t.createdAt(), 2, List.of(), null);

        assertThat(transacoes.update(a.usuario(), trocada, 0, DEPOIS)).contains(trocada);
        assertThat(transacoes.update(a.usuario(), limpa, 1, DEPOIS)).contains(limpa);
        assertThat(transacoes.find(a.usuario(), t.id())).contains(limpa);
    }

    @Test
    void deve_mover_o_saldo_e_entregar_a_categoria_so_ao_dono_do_que_esta_vivo() {
        // prova: o dono no SQL das duas portas novas · mata: UPDATE do saldo sem user_id ou sem deleted_at, ou que sobe
        // a versão; categoria partilhada de outra pessoa ou excluída; a do sistema negada
        Dono a = dono();
        Dono b = dono();
        UUID propria = UUID.randomUUID();
        jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                + "values (?, ?, 'Teste Propria', 'EXPENSE', now(), now(), 0)", propria, a.usuario());

        assertThat(saldos.move(b.usuario(), a.conta(), Money.of("5.00", "BRL"))).isFalse();
        assertThat(saldos.move(a.usuario(), a.conta(), Money.of("-2.00", "BRL"))).isTrue();
        assertThat(jdbc.queryForObject("select balance::text || ' ' || version from accounts where id = ?",
                String.class, a.conta())).isEqualTo("-2.0000 0");
        jdbc.update("update accounts set deleted_at = now() where id = ?", a.conta());
        assertThat(saldos.move(a.usuario(), a.conta(), Money.of("1.00", "BRL"))).isFalse();

        assertThat(categorias.lock(a.usuario(), propria)).isPresent();
        assertThat(categorias.lock(a.usuario(), ALIMENTACAO)).isPresent();
        assertThat(categorias.lock(b.usuario(), propria)).isEmpty();
        jdbc.update("update categories set deleted_at = now() where id = ?", propria);
        assertThat(categorias.lock(a.usuario(), propria)).isEmpty();
    }

    @Test
    void deve_contar_como_uso_so_a_transacao_viva_do_dono_naquela_conta() {
        // prova: o que recusa a exclusão da conta · mata: contar apagada; sem user_id; sem account_id
        Dono a = dono();
        Dono b = dono();
        assertThat(transacoes.existsInAccount(a.usuario(), a.conta())).isFalse();
        Transaction t = gravada(a, null);

        assertThat(transacoes.existsInAccount(a.usuario(), a.conta())).isTrue();
        assertThat(transacoes.existsInAccount(b.usuario(), a.conta())).isFalse();
        assertThat(transacoes.existsInAccount(a.usuario(), b.conta())).isFalse();
        transacoes.softDelete(a.usuario(), t.id(), DEPOIS);
        assertThat(transacoes.existsInAccount(a.usuario(), a.conta())).isFalse();
    }

    @Test
    void deve_soltar_a_categoria_so_das_transacoes_do_dono_e_expurgar_tambem_as_apagadas() {
        // prova: os dois ouvintes no SQL · mata: update sem user_id (a do sistema é de todos); sem category_id; expurgo
        // que deixa a apagada; expurgo sem user_id
        Dono a = dono();
        Dono b = dono();
        Transaction minha = gravada(a, ALIMENTACAO);
        Transaction deOutra = gravada(a, MERCADO);
        Transaction alheia = gravada(b, ALIMENTACAO);

        transacoes.uncategorize(a.usuario(), ALIMENTACAO, DEPOIS);

        assertThat(transacoes.find(a.usuario(), minha.id())).hasValueSatisfying(t -> {
            assertThat(t.categoryId()).isNull();
            assertThat(t.categorySource()).isEqualTo(Transaction.CategorySource.NONE);
            assertThat(t.version()).isEqualTo(1);
        });
        assertThat(transacoes.find(a.usuario(), deOutra.id())).contains(deOutra);
        assertThat(transacoes.find(b.usuario(), alheia.id())).contains(alheia);

        transacoes.softDelete(a.usuario(), minha.id(), DEPOIS);
        transacoes.purge(a.usuario());

        assertThat(jdbc.queryForList("select id from transactions where user_id in (?, ?)", UUID.class, a.usuario(),
                b.usuario())).isEqualTo(List.of(alheia.id()));
    }
}
