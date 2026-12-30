package com.fintrack.accounts.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.DeleteAccount;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.accounts.domain.event.AccountDeleted;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.testsupport.IntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** M-0047: o SQL de {@code accounts} direto na porta, e o evento de exclusão dentro da transação. */
@IntegrationTest
@Import(ContaNaPortaIT.Ouvinte.class)
@Tag("seguranca")
class ContaNaPortaIT {

    private static final Instant CRIADA = Instant.parse("2026-01-15T12:00:00Z");
    private static final Instant DEPOIS = Instant.parse("2026-03-04T05:06:07Z");

    /** Faz o papel do ouvinte que a M-0049 terá: recusa a exclusão de uma conta em uso. */
    static class Recusa {
        final List<String> vistos = new ArrayList<>();
        UUID emUso;

        @EventListener
        void aoExcluir(AccountDeleted evento) {
            vistos.add(evento.accountId() + " " + TransactionSynchronizationManager.isActualTransactionActive());
            if (evento.accountId().equals(emUso)) {
                throw new ConflitoException();
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Ouvinte {
        @Bean
        Recusa recusa() {
            return new Recusa();
        }
    }

    @Autowired
    AccountStore contas;

    @Autowired
    DeleteAccount excluir;

    @Autowired
    Recusa recusa;

    @Autowired
    JdbcTemplate jdbc;

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private AccountView conta(UUID dono) {
        AccountView nova = new AccountView(UUID.randomUUID(), AccountType.CREDIT_CARD, "Teste", null, "0042",
                Money.of("100.00", "BRL"), Money.of("100.00", "BRL"), Money.of("900.00", "BRL"), 10, 20, CRIADA, 0);
        contas.insert(dono, nova);
        return nova;
    }

    private Map<String, Object> linha(UUID id) {
        return jdbc.queryForMap("select * from accounts where id = ?", id);
    }

    private static UpdateAccountCommand mudanca(UUID dono, UUID id, long versao, String nome, Money abertura,
            Set<String> limpos) {
        return new UpdateAccountCommand(dono, id, versao, nome, abertura, null, null, null, null, null, limpos, null);
    }

    private static PedidoDePagina porNome() {
        return new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.ASC);
    }

    @Test
    void deve_gravar_a_conta_nas_colunas_certas_com_a_hora_e_o_autor() {
        // prova: o insert · mata: now() do banco; created_by nulo; colunas trocadas
        UUID dono = usuario();
        AccountView nova = conta(dono);

        Map<String, Object> l = linha(nova.id());
        assertThat(l).containsEntry("user_id", dono).containsEntry("type", "CREDIT_CARD")
                .containsEntry("number_masked", "0042").containsEntry("balance_currency", "BRL")
                .containsEntry("created_by", dono).containsEntry("version", 0L);
        assertThat(((Timestamp) l.get("created_at")).toInstant()).isEqualTo(CRIADA);
        assertThat(((Timestamp) l.get("balance_updated_at")).toInstant()).isEqualTo(CRIADA);
        assertThat(contas.find(dono, nova.id())).contains(nova);
    }

    @Test
    void deve_mudar_so_o_que_veio_e_so_para_o_dono_na_versao_certa() {
        // prova: where id, user_id, version e deleted_at · mata: sem um dos filtros; coalesce que apaga; version sem +1
        UUID dono = usuario();
        AccountView nova = conta(dono);
        Map<String, Object> antes = linha(nova.id());

        assertThat(contas.update(mudanca(usuario(), nova.id(), 0, "Teste B", null, Set.of()), DEPOIS)).isEmpty();
        assertThat(contas.update(mudanca(dono, nova.id(), 1, "Teste B", null, Set.of()), DEPOIS)).isEmpty();
        assertThat(linha(nova.id())).isEqualTo(antes);

        AccountView editada = contas.update(mudanca(dono, nova.id(), 0, "Teste Nova", null, Set.of("closingDay")),
                DEPOIS).orElseThrow();

        assertThat(editada).isEqualTo(new AccountView(nova.id(), nova.type(), "Teste Nova", null, "0042",
                nova.openingBalance(), nova.balance(), nova.creditLimit(), null, 20, CRIADA, 1));
        Map<String, Object> depois = linha(nova.id());
        assertThat(((Timestamp) depois.get("updated_at")).toInstant()).isEqualTo(DEPOIS);
        assertThat(depois.get("balance_updated_at")).isEqualTo(antes.get("balance_updated_at"));

        jdbc.update("update accounts set deleted_at = now() where id = ?", nova.id());
        assertThat(contas.update(mudanca(dono, nova.id(), 1, "Teste C", null, Set.of()), DEPOIS)).isEmpty();
    }

    @Test
    void deve_gravar_o_valor_novo_de_cada_opcional_e_limpar_um_por_um() {
        // prova: cada coluna do PATCH recebe o seu parâmetro · mata: coalesce invertido (o gravado vence o novo);
        // fechamento e vencimento trocados; null de limite ou de vencimento ignorado
        UUID dono = usuario();
        AccountView nova = conta(dono);
        List<UUID> bancos = jdbc.queryForList("select id from institutions order by id limit 2", UUID.class);
        jdbc.update("update accounts set institution_id = ? where id = ?", bancos.get(0), nova.id());

        AccountView editada = contas.update(new UpdateAccountCommand(dono, nova.id(), 0, null, null, bancos.get(1),
                "9876", Money.of("700.00", "BRL"), 3, 9, Set.of(), null), DEPOIS).orElseThrow();

        assertThat(editada).isEqualTo(new AccountView(nova.id(), nova.type(), "Teste", bancos.get(1), "9876",
                nova.openingBalance(), nova.balance(), Money.of("700.00", "BRL"), 3, 9, CRIADA, 1));
        assertThat(contas.find(dono, nova.id())).contains(editada);

        AccountView limpa = contas.update(mudanca(dono, nova.id(), 1, null, null, Set.of("creditLimit", "dueDay")),
                DEPOIS).orElseThrow();

        assertThat(limpa).isEqualTo(new AccountView(nova.id(), nova.type(), "Teste", bancos.get(1), "9876",
                nova.openingBalance(), nova.balance(), null, 3, null, CRIADA, 2));
    }

    @Test
    void deve_marcar_a_hora_do_saldo_quando_a_abertura_o_desloca() {
        // prova: balance_updated_at acompanha o saldo · mata: coluna esquecida no update
        UUID dono = usuario();
        AccountView nova = conta(dono);

        AccountView editada = contas.update(mudanca(dono, nova.id(), 0, null, Money.of("130.00", "BRL"), Set.of()),
                DEPOIS).orElseThrow();

        assertThat(editada.balance()).isEqualTo(Money.of("130.00", "BRL"));
        assertThat(((Timestamp) linha(nova.id()).get("balance_updated_at")).toInstant()).isEqualTo(DEPOIS);
    }

    @Test
    void deve_filtrar_por_dono_e_por_excluida_na_leitura_na_lista_e_na_exclusao() {
        // prova: todo SQL com user_id e deleted_at · mata: find, list, count ou delete sem um dos filtros
        UUID dono = usuario();
        UUID outro = usuario();
        AccountView viva = conta(dono);
        AccountView excluida = conta(dono);
        conta(outro);

        assertThat(contas.softDelete(outro, viva.id(), DEPOIS)).isFalse();
        assertThat(contas.softDelete(dono, excluida.id(), DEPOIS)).isTrue();
        assertThat(contas.softDelete(dono, excluida.id(), DEPOIS)).isFalse();

        assertThat(contas.find(dono, excluida.id())).isEmpty();
        assertThat(contas.find(outro, viva.id())).isEmpty();
        assertThat(contas.list(dono, null, porNome()).content()).containsExactly(viva);
        assertThat(contas.list(dono, null, porNome()).page().totalElements()).isEqualTo(1);
        assertThat(((Timestamp) linha(excluida.id()).get("deleted_at")).toInstant()).isEqualTo(DEPOIS);
    }

    @Test
    void deve_apagar_de_vez_so_as_contas_do_usuario_expurgado() {
        // prova: o expurgo leva também as excluídas e nada de outro · mata: delete só das vivas; delete sem where
        UUID dono = usuario();
        UUID outro = usuario();
        AccountView excluida = conta(dono);
        conta(dono);
        AccountView alheia = conta(outro);
        contas.softDelete(dono, excluida.id(), DEPOIS);

        contas.purge(dono);

        assertThat(jdbc.queryForObject("select count(*) from accounts where user_id = ?", Integer.class, dono))
                .isZero();
        assertThat(contas.find(outro, alheia.id())).isPresent();
    }

    @Test
    void deve_publicar_a_exclusao_na_transacao_e_desfaze_la_quando_o_ouvinte_recusa() {
        // prova: D9, quem usa a conta consegue recusar · mata: evento fora da transação ou depois do commit; ouvinte
        // assíncrono; trilha gravada da exclusão recusada
        UUID dono = usuario();
        AccountView livre = conta(dono);
        AccountView emUso = conta(dono);
        recusa.emUso = emUso.id();

        excluir.delete(dono, livre.id(), "203.0.113.7");
        assertThatThrownBy(() -> excluir.delete(dono, emUso.id(), "203.0.113.7"))
                .isInstanceOf(ConflitoException.class);

        assertThat(recusa.vistos).containsExactly(livre.id() + " true", emUso.id() + " true");
        assertThat(contas.find(dono, emUso.id())).isPresent();
        assertThat(jdbc.queryForList("select entity_id from audit_log where action = 'ACCOUNT_DELETED' "
                + "and actor_user_id = ?", UUID.class, dono)).containsExactly(livre.id());
    }
}
