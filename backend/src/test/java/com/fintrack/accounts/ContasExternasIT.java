package com.fintrack.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.accounts.application.port.in.BankAccount;
import com.fintrack.accounts.application.port.in.LinkBankAccounts;
import com.fintrack.accounts.application.port.in.LinkBankAccountsCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.testsupport.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0065: as contas vindas da conexão contra o Postgres. */
@IntegrationTest
@Tag("seguranca")
class ContasExternasIT {

    private static final UUID NUBANK = UUID.fromString("019b76da-a800-7000-8000-000000000001");
    private static final UUID ITAU = UUID.fromString("019b76da-a800-7000-8000-000000000004");

    @Autowired
    LinkBankAccounts ligar;

    @Autowired
    JdbcTemplate jdbc;

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID conexao(UUID dono) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into bank_connections (id, user_id, institution_id, provider, status, created_at, "
                + "updated_at, version) values (?, ?, ?, 'simulado', 'ACTIVE', now(), now(), 0)", id, dono, NUBANK);
        return id;
    }

    /** Conta manual: abertura 100, saldo 70, como se houvesse 30 de saída efetivada. */
    private UUID manual(UUID dono) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into accounts (id, user_id, institution_id, type, name, number_masked, opening_balance, "
                + "balance, balance_currency, balance_updated_at, created_at, updated_at, version) values (?, ?, ?, "
                + "'CHECKING', 'Teste Manual', '0042', 100, 70, 'BRL', now(), now(), now(), 0)", id, dono, NUBANK);
        return id;
    }

    private static BankAccount externa(String id, String saldo) {
        return new BankAccount(id, AccountType.CHECKING, "Teste do Banco", "0042", new CurrencyCode("BRL"),
                saldo == null ? null : Money.of(saldo, "BRL"));
    }

    private Map<String, UUID> entregar(UUID dono, UUID conexao, BankAccount... externas) {
        return ligar.link(new LinkBankAccountsCommand(dono, conexao, NUBANK, List.of(externas)));
    }

    private Map<String, Object> linha(UUID id) {
        return jdbc.queryForMap("select name, institution_id, type, number_masked, balance_currency, "
                + "opening_balance::text as abertura, balance::text as saldo, bank_connection_id, external_id, "
                + "created_by, version, deleted_at from accounts where id = ?", id);
    }

    private int contasDe(UUID dono) {
        return jdbc.queryForObject("select count(*) from accounts where user_id = ?", Integer.class, dono);
    }

    @Test
    void deve_criar_e_na_segunda_entrega_devolver_as_mesmas_sem_duplicar() {
        // prova: criar e repetir no banco · mata: colunas trocadas; sem external_id; duplicar; nome da pessoa
        // sobrescrito; versão subindo a cada sincronização
        UUID dono = usuario();
        UUID conexao = conexao(dono);
        BankAccount cartao = new BankAccount("test-ext-2", AccountType.CREDIT_CARD, "Teste Cartão", "9876",
                new CurrencyCode("BRL"), Money.of("-350.10", "BRL"));

        Map<String, UUID> ids = entregar(dono, conexao, externa("test-ext-1", "500.00"), cartao);

        assertThat(ids).containsOnlyKeys("test-ext-1", "test-ext-2");
        UUID corrente = ids.get("test-ext-1");
        assertThat(linha(corrente)).containsEntry("name", "Teste do Banco").containsEntry("institution_id", NUBANK)
                .containsEntry("type", "CHECKING").containsEntry("number_masked", "0042")
                .containsEntry("balance_currency", "BRL").containsEntry("abertura", "500.0000")
                .containsEntry("saldo", "500.0000").containsEntry("bank_connection_id", conexao)
                .containsEntry("external_id", "test-ext-1").containsEntry("created_by", dono)
                .containsEntry("version", 0L);
        assertThat(linha(ids.get("test-ext-2"))).containsEntry("saldo", "-350.1000");
        jdbc.update("update accounts set name = 'Teste Renomeada' where id = ?", corrente);

        assertThat(entregar(dono, conexao, externa("test-ext-1", "480.00"), cartao)).isEqualTo(ids);

        assertThat(contasDe(dono)).isEqualTo(2);
        assertThat(linha(corrente)).containsEntry("name", "Teste Renomeada").containsEntry("saldo", "480.0000")
                .containsEntry("abertura", "480.0000").containsEntry("version", 0L);
    }

    @Test
    void deve_adotar_a_conta_manual_e_ajustar_a_abertura_para_ela_continuar_fechando() {
        // prova: D4 e D5 · mata: abertura = informado (perde os 30 de saída); conta nova; nome trocado
        UUID dono = usuario();
        UUID manual = manual(dono);
        UUID conexao = conexao(dono);

        assertThat(entregar(dono, conexao, externa("test-ext-1", "500.00")))
                .containsExactly(Map.entry("test-ext-1", manual));

        assertThat(linha(manual)).containsEntry("saldo", "500.0000").containsEntry("abertura", "530.0000")
                .containsEntry("name", "Teste Manual").containsEntry("bank_connection_id", conexao)
                .containsEntry("external_id", "test-ext-1").containsEntry("version", 0L);
        assertThat(contasDe(dono)).isEqualTo(1);
        assertThat(jdbc.queryForList("select action from audit_log where entity_id = ?", String.class, manual))
                .containsExactly("ACCOUNT_LINKED");
    }

    @Test
    void deve_continuar_fechando_quando_o_id_externo_vem_repetido() {
        // prova (2º confronto): a invariante com id repetido, na adoção e na conta já ligada · mata: ajustar a abertura
        // duas vezes sobre saldo velho; ficar com a primeira ocorrência
        UUID dono = usuario();
        UUID manual = manual(dono);
        UUID conexao = conexao(dono);

        entregar(dono, conexao, externa("test-ext-1", "500.00"), externa("test-ext-1", "600.00"));

        assertThat(linha(manual)).containsEntry("saldo", "600.0000").containsEntry("abertura", "630.0000");

        entregar(dono, conexao, externa("test-ext-1", "80.00"), externa("test-ext-1", "90.00"));

        assertThat(linha(manual)).containsEntry("saldo", "90.0000").containsEntry("abertura", "120.0000");
        assertThat(contasDe(dono)).isEqualTo(1);
    }

    @Test
    void deve_manter_o_saldo_da_conta_adotada_quando_o_banco_nao_o_informa() {
        // prova: sem saldo informado, segue a soma · mata: zerar saldo ou abertura
        UUID dono = usuario();
        UUID manual = manual(dono);

        entregar(dono, conexao(dono), externa("test-ext-1", null));

        assertThat(linha(manual)).containsEntry("saldo", "70.0000").containsEntry("abertura", "100.0000")
                .containsEntry("external_id", "test-ext-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "institution_id = '019b76da-a800-7000-8000-000000000004'", "institution_id = null", "type = 'SAVINGS'",
        "balance_currency = 'USD'", "number_masked = '0043'", "number_masked = null", "deleted_at = now()"})
    void nao_deve_adotar_a_conta_que_falha_em_um_criterio(String mudanca) {
        // prova: cada critério da candidata no SQL, um por vez · mata: sem o filtro daquela coluna
        UUID dono = usuario();
        UUID candidata = manual(dono);
        jdbc.update("update accounts set " + mudanca + " where id = ?", candidata);

        Map<String, UUID> ids = entregar(dono, conexao(dono), externa("test-ext-1", "500.00"));

        assertThat(ids.get("test-ext-1")).isNotEqualTo(candidata);
        assertThat(linha(candidata)).containsEntry("saldo", "70.0000").containsEntry("external_id", null);
    }

    @Test
    void nao_deve_adotar_a_conta_de_outra_pessoa_nem_a_de_outra_conexao() {
        // prova: dono e «sem outra conexão viva» · mata: sem user_id na busca; sem «bank_connection_id is null»
        UUID outro = usuario();
        UUID alheia = manual(outro);
        UUID dono = usuario();
        UUID primeira = entregar(dono, conexao(dono), externa("test-ext-1", "500.00")).get("test-ext-1");
        UUID segundaConexao = conexao(dono);

        UUID segunda = entregar(dono, segundaConexao, externa("test-ext-1", "900.00")).get("test-ext-1");

        assertThat(segunda).isNotIn(primeira, alheia);
        assertThat(linha(primeira)).containsEntry("saldo", "500.0000");
        assertThat(linha(alheia)).containsEntry("saldo", "70.0000").containsEntry("bank_connection_id", null);
    }

    @Test
    void deve_adotar_a_propria_conta_ainda_que_outra_pessoa_tenha_uma_igual() {
        // prova (confronto): a conta alheia não entra na contagem · mata: busca da candidata sem «user_id», que o caso
        // acima só pega com sobra de outros casos no banco, porque a adoção também filtra o dono
        manual(usuario());
        UUID dono = usuario();
        UUID propria = manual(dono);

        assertThat(entregar(dono, conexao(dono), externa("test-ext-1", null)))
                .containsExactly(Map.entry("test-ext-1", propria));
    }

    @Test
    void deve_criar_uma_terceira_quando_ha_duas_candidatas() {
        // prova: candidata única · mata: «limit 1» na busca
        UUID dono = usuario();
        UUID a = manual(dono);
        UUID b = manual(dono);

        assertThat(entregar(dono, conexao(dono), externa("test-ext-1", null)).get("test-ext-1")).isNotIn(a, b);

        assertThat(contasDe(dono)).isEqualTo(3);
    }

    @Test
    void nao_deve_recriar_nem_tocar_a_conta_conectada_que_a_pessoa_excluiu() {
        // prova: excluída não renasce · mata: busca por id externo com «deleted_at is null»
        UUID dono = usuario();
        UUID conexao = conexao(dono);
        UUID conta = entregar(dono, conexao, externa("test-ext-1", "500.00")).get("test-ext-1");
        jdbc.update("update accounts set deleted_at = now() where id = ?", conta);

        assertThat(entregar(dono, conexao, externa("test-ext-1", "900.00"))).isEmpty();

        assertThat(contasDe(dono)).isEqualTo(1);
        assertThat(linha(conta)).containsEntry("saldo", "500.0000");
    }

    @Test
    void deve_desfazer_a_entrega_inteira_com_409_quando_o_saldo_nao_cabe_na_conta_nova() {
        // prova: NUMERIC(19,4) · mata: 500 do banco; metade da entrega gravada
        UUID dono = usuario();
        UUID conexao = conexao(dono);

        assertThatThrownBy(() -> entregar(dono, conexao, externa("test-ext-1", "1.00"),
                externa("test-ext-2", "1000000000000000.00"))).isInstanceOf(ConflitoException.class);

        assertThat(contasDe(dono)).isZero();
    }

    @Test
    void deve_responder_409_quando_o_saldo_informado_estoura_a_conta_que_ja_existe() {
        // prova: o estouro também no ajuste, pela abertura calculada · mata: 500; saldo gravado sem a abertura
        UUID dono = usuario();
        UUID manual = manual(dono);

        assertThatThrownBy(() -> entregar(dono, conexao(dono), externa("test-ext-1", "999999999999999.00")))
                .isInstanceOf(ConflitoException.class);

        assertThat(linha(manual)).containsEntry("saldo", "70.0000").containsEntry("external_id", null);
    }
}
