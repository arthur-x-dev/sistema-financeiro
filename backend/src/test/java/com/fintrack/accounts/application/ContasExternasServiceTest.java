package com.fintrack.accounts.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.BankAccount;
import com.fintrack.accounts.application.port.in.LinkBankAccountsCommand;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.application.port.out.InstitutionStore;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/** M-0065: as regras de criar, repetir e adotar a conta que vem do banco, com as portas de saída dubladas. */
class ContasExternasServiceTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T05:06:07Z");
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CONEXAO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000009");
    private static final UUID BANCO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final UUID MENOR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a1");
    private static final UUID MAIOR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a2");
    private static final CurrencyCode BRL = new CurrencyCode("BRL");

    private final AccountStore contas = mock(AccountStore.class);
    private final TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);
    private final AccountService servico = new AccountService(contas, mock(InstitutionStore.class), trilha,
            Clock.fixed(AGORA, ZoneOffset.UTC), TransactionOperations.withoutTransaction(),
            mock(ApplicationEventPublisher.class));

    @BeforeEach
    void inserirSemColisao() {
        when(contas.insertLinked(any(), any(), anyString())).thenReturn(true);
    }

    private static Money brl(String valor) {
        return valor == null ? null : Money.of(valor, "BRL");
    }

    private static BankAccount externa(String id, AccountType tipo, String nome, String final4, String saldo) {
        return new BankAccount(id, tipo, nome, final4, BRL, brl(saldo));
    }

    private static BankAccount corrente(String id, String saldo) {
        return externa(id, AccountType.CHECKING, "Teste Corrente", "0042", saldo);
    }

    private Map<String, UUID> entregar(UUID instituicao, BankAccount... externas) {
        return servico.link(new LinkBankAccountsCommand(DONO, CONEXAO, instituicao, List.of(externas)));
    }

    private AccountView inserida() {
        ArgumentCaptor<AccountView> conta = ArgumentCaptor.forClass(AccountView.class);
        verify(contas).insertLinked(any(), conta.capture(), anyString());
        return conta.getValue();
    }

    private void jaLigada(String externa, UUID conta, CurrencyCode moeda, boolean excluida) {
        when(contas.findByExternalId(DONO, CONEXAO, externa))
                .thenReturn(Optional.of(new AccountStore.Linked(conta, moeda, excluida)));
    }

    @Test
    void deve_criar_a_conta_com_o_saldo_do_banco_a_conexao_e_a_trilha_sem_valor() {
        // prova: criação · mata: abertura zero; instituição ou final esquecidos; sem bankConnectionId; sinal do cartão
        // trocado; ACCOUNT_CREATED ausente; valor ou nome na trilha
        Map<String, UUID> ids = entregar(BANCO, externa("test-ext-1", AccountType.CREDIT_CARD, "Teste Cartão", "4321",
                "-350.10"));

        AccountView nova = inserida();
        assertThat(nova).isEqualTo(new AccountView(nova.id(), AccountType.CREDIT_CARD, "Teste Cartão", BANCO, "4321",
                brl("-350.10"), brl("-350.10"), null, null, null, AGORA, 0, CONEXAO));
        assertThat(ids).containsExactly(Map.entry("test-ext-1", nova.id()));
        verify(contas).insertLinked(DONO, nova, "test-ext-1");
        ArgumentCaptor<EventoDeAuditoria> evento = ArgumentCaptor.forClass(EventoDeAuditoria.class);
        verify(trilha).registrar(evento.capture());
        assertThat(evento.getValue().acao()).isEqualTo("ACCOUNT_CREATED");
        assertThat(evento.getValue().ator()).isEqualTo(DONO);
        assertThat(evento.getValue().idDaEntidade()).isEqualTo(nova.id());
        assertThat(String.valueOf(evento.getValue().detalhes())).doesNotContain("Teste Cartão", "350", "4321");
    }

    @Test
    void deve_criar_com_zero_na_moeda_da_conta_quando_o_banco_nao_informa_saldo() {
        // prova: sem saldo, segue a soma · mata: nulo no saldo; zero em BRL ou com duas casas para toda moeda
        entregar(null, new BankAccount("test-ext-1", AccountType.OTHER, "Teste Iene", null, new CurrencyCode("JPY"),
                null));

        AccountView nova = inserida();
        assertThat(nova.openingBalance()).isEqualTo(Money.of("0", "JPY"));
        assertThat(nova.balance()).isEqualTo(Money.of("0", "JPY"));
        verify(contas, never()).reportBalance(any(), any(), any(), any());
    }

    @Test
    void deve_devolver_a_conta_ja_ligada_e_so_gravar_o_saldo_dela() {
        // prova: repetir não duplica nem adota · mata: criar de novo; adotar outra; nome sobrescrito; trilha repetida;
        // saldo não atualizado
        jaLigada("test-ext-1", MENOR, BRL, false);

        assertThat(entregar(BANCO, corrente("test-ext-1", "500.00"))).containsExactly(Map.entry("test-ext-1", MENOR));

        verify(contas).reportBalance(DONO, MENOR, brl("500.00"), AGORA);
        verify(contas, never()).insertLinked(any(), any(), any());
        verify(contas, never()).adopt(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(trilha);
    }

    @Test
    void deve_omitir_a_conta_que_a_pessoa_excluiu_sem_escrever_nada() {
        // prova: excluída não renasce · mata: criar outra; devolver o id; gravar saldo na excluída
        jaLigada("test-ext-1", MENOR, BRL, true);

        assertThat(entregar(BANCO, corrente("test-ext-1", "500.00"))).isEmpty();

        verify(contas, never()).insertLinked(any(), any(), any());
        verify(contas, never()).adopt(any(), any(), any(), any(), any(), any());
        verify(contas, never()).reportBalance(any(), any(), any(), any());
        verifyNoInteractions(trilha);
    }

    @Test
    void deve_manter_o_saldo_quando_o_banco_passa_a_informar_outra_moeda() {
        // prova: moeda diferente não é convertida nem gravada · mata: gravar o número na moeda da conta
        jaLigada("test-ext-1", MENOR, new CurrencyCode("USD"), false);

        assertThat(entregar(BANCO, corrente("test-ext-1", "500.00"))).containsExactly(Map.entry("test-ext-1", MENOR));

        verify(contas, never()).reportBalance(any(), any(), any(), any());
    }

    @Test
    void deve_adotar_a_unica_candidata_e_gravar_nela_o_saldo() {
        // prova: D5 · mata: criar conta nova; candidata buscada sem um dos critérios; sem trilha da adoção
        when(contas.findAdoptable(DONO, BANCO, AccountType.CHECKING, BRL, "0042")).thenReturn(List.of(MENOR));
        when(contas.adopt(DONO, MENOR, CONEXAO, BANCO, corrente("test-ext-1", "500.00"), AGORA)).thenReturn(true);

        assertThat(entregar(BANCO, corrente("test-ext-1", "500.00"))).containsExactly(Map.entry("test-ext-1", MENOR));

        verify(contas).reportBalance(DONO, MENOR, brl("500.00"), AGORA);
        verify(contas, never()).insertLinked(any(), any(), any());
        ArgumentCaptor<EventoDeAuditoria> evento = ArgumentCaptor.forClass(EventoDeAuditoria.class);
        verify(trilha).registrar(evento.capture());
        assertThat(evento.getValue().acao()).isEqualTo("ACCOUNT_LINKED");
        assertThat(evento.getValue().idDaEntidade()).isEqualTo(MENOR);
    }

    @Test
    void deve_criar_quando_ha_mais_de_uma_candidata() {
        // prova: sem adivinhar · mata: adotar a primeira
        when(contas.findAdoptable(DONO, BANCO, AccountType.CHECKING, BRL, "0042")).thenReturn(List.of(MENOR, MAIOR));

        entregar(BANCO, corrente("test-ext-1", null));

        verify(contas, never()).adopt(any(), any(), any(), any(), any(), any());
        assertThat(inserida().id()).isNotIn(MENOR, MAIOR);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"-, 0042", "0198a1b2-c3d4-7e5f-8a9b-000000000003, -", "-, -"})
    void deve_criar_sem_procurar_candidata_quando_falta_instituicao_ou_final(UUID instituicao, String final4) {
        // prova: sem instituição ou 4 dígitos não há identidade · mata: procurar com «is not distinct from»
        entregar(instituicao, externa("test-ext-1", AccountType.CHECKING, "Teste", final4, null));

        verify(contas, never()).findAdoptable(any(), any(), any(), any(), any());
        inserida();
    }

    @Test
    void nao_deve_adotar_quando_duas_contas_do_banco_disputam_a_mesma_candidata() {
        // prova: duas externas iguais na entrega · mata: a primeira da lista leva a conta manual
        when(contas.findAdoptable(DONO, BANCO, AccountType.CHECKING, BRL, "0042")).thenReturn(List.of(MENOR));
        when(contas.adopt(any(), any(), any(), any(), any(), any())).thenReturn(true);

        Map<String, UUID> ids = entregar(BANCO, corrente("test-ext-1", null), corrente("test-ext-2", null));

        verify(contas, never()).adopt(any(), any(), any(), any(), any(), any());
        verify(contas, times(2)).insertLinked(any(), any(), anyString());
        assertThat(ids.values()).hasSize(2).doesNotContain(MENOR).doesNotHaveDuplicates();
    }

    @Test
    void deve_adotar_a_candidata_quando_o_banco_repete_a_mesma_conta_na_entrega() {
        // prova (confronto): quem disputa é o id externo, e vale a última ocorrência · mata: contar a repetição como
        // segunda conta e criar outra ao lado da manual; usar a primeira (saldo e final velhos)
        BankAccount ultima = corrente("test-ext-1", "2.00");
        when(contas.findAdoptable(DONO, BANCO, AccountType.CHECKING, BRL, "0042")).thenReturn(List.of(MENOR));
        when(contas.adopt(DONO, MENOR, CONEXAO, BANCO, ultima, AGORA)).thenReturn(true);

        Map<String, UUID> ids = entregar(BANCO,
                externa("test-ext-1", AccountType.CHECKING, "Teste Velha", "9999", "1.00"), ultima);

        assertThat(ids).containsExactly(Map.entry("test-ext-1", MENOR));
        verify(contas).adopt(DONO, MENOR, CONEXAO, BANCO, ultima, AGORA);
        verify(contas).reportBalance(DONO, MENOR, brl("2.00"), AGORA);
        verify(contas).reportBalance(any(), any(), any(), any());
        verify(contas, never()).insertLinked(any(), any(), any());
    }

    @Test
    void deve_criar_uma_conta_so_com_o_nome_e_o_saldo_da_ultima_ocorrencia() {
        // prova (confronto): id repetido em conta nova · mata: duas inserções; nome ou saldo da primeira
        Map<String, UUID> ids = entregar(BANCO,
                externa("test-ext-1", AccountType.CHECKING, "Teste Velha", "0042", "1.00"),
                externa("test-ext-1", AccountType.CHECKING, "Teste Nova", "0042", "2.00"));

        AccountView nova = inserida();
        assertThat(nova.name()).isEqualTo("Teste Nova");
        assertThat(nova.balance()).isEqualTo(brl("2.00"));
        assertThat(ids).containsExactly(Map.entry("test-ext-1", nova.id()));
        verify(contas, never()).reportBalance(any(), any(), any(), any());
    }

    @Test
    void deve_gravar_na_conta_ja_ligada_so_o_saldo_da_ultima_ocorrencia() {
        // prova (confronto): id repetido em conta ligada · mata: gravar o saldo da primeira; criar segunda conta
        jaLigada("test-ext-1", MENOR, BRL, false);

        Map<String, UUID> ids = entregar(BANCO, corrente("test-ext-1", "1.00"), corrente("test-ext-1", "2.00"));

        assertThat(ids).containsExactly(Map.entry("test-ext-1", MENOR));
        verify(contas).reportBalance(DONO, MENOR, brl("2.00"), AGORA);
        verify(contas).reportBalance(any(), any(), any(), any());
        verify(contas, never()).insertLinked(any(), any(), any());
    }

    @Test
    void deve_criar_quando_outra_conexao_leva_a_candidata_antes() {
        // prova: adoção disputada · mata: ignorar o false de adopt e devolver a conta da outra
        when(contas.findAdoptable(DONO, BANCO, AccountType.CHECKING, BRL, "0042")).thenReturn(List.of(MENOR));
        when(contas.adopt(DONO, MENOR, CONEXAO, BANCO, corrente("test-ext-1", "1.00"), AGORA)).thenReturn(false);

        Map<String, UUID> ids = entregar(BANCO, corrente("test-ext-1", "1.00"));

        assertThat(ids).containsExactly(Map.entry("test-ext-1", inserida().id()));
        verify(contas, never()).reportBalance(any(), eq(MENOR), any(), any());
    }

    @Test
    void deve_reler_a_conta_quando_a_mesma_entrega_a_criou_antes() {
        // prova: a corrida da mesma conexão · mata: devolver o id que não foi gravado; trilha de conta que não nasceu
        // a outra entrega grava entre a busca e o insert, quantas vezes quer que se busque antes
        when(contas.insertLinked(any(), any(), anyString())).thenAnswer(i -> {
            jaLigada("test-ext-1", MENOR, BRL, false);
            return false;
        });

        assertThat(entregar(BANCO, corrente("test-ext-1", "7.00"))).containsExactly(Map.entry("test-ext-1", MENOR));

        verify(contas).reportBalance(DONO, MENOR, brl("7.00"), AGORA);
        verifyNoInteractions(trilha);
    }

    static Stream<Arguments> nomesDoBanco() {
        return Stream.of(
                Arguments.of("  Teste Conta  ", "Teste Conta"),
                Arguments.of("a".repeat(150), "a".repeat(100)),
                Arguments.of("Teste\u0000 \u202EConta\n", "Teste Conta"),
                // o par de surrogates na posição 100 não é partido ao meio
                Arguments.of("a".repeat(99) + "\uD83D\uDE00", "a".repeat(99)),
                Arguments.of("   ", "Conta conectada"),
                Arguments.of("\u200E\u2800", "Conta conectada"),
                Arguments.of(null, "Conta conectada"));
    }

    @ParameterizedTest
    @MethodSource("nomesDoBanco")
    void deve_gravar_o_nome_do_banco_dentro_da_regra_do_nome_de_exibicao(String doBanco, String gravado) {
        // prova: texto de fora cabe na regra do POST e no banco · mata: sem corte; controle ou inversor gravado;
        // U+0000 (500 no insert); nome vazio
        entregar(BANCO, externa("test-ext-1", AccountType.CHECKING, doBanco, "0042", null));

        assertThat(inserida().name()).isEqualTo(gravado);
    }

    @Test
    void deve_gravar_os_saldos_em_ordem_crescente_de_conta() {
        // prova: ordem de trava da 5.1 · mata: gravar na ordem da entrega (deadlock com a transferência)
        jaLigada("test-ext-maior", MAIOR, BRL, false);
        jaLigada("test-ext-menor", MENOR, BRL, false);

        entregar(BANCO, corrente("test-ext-maior", "2.00"), corrente("test-ext-menor", "1.00"));

        InOrder ordem = inOrder(contas);
        ordem.verify(contas).reportBalance(DONO, MENOR, brl("1.00"), AGORA);
        ordem.verify(contas).reportBalance(DONO, MAIOR, brl("2.00"), AGORA);
    }

    @Test
    void nao_deve_mostrar_nome_final_nem_saldo_no_texto_do_comando() {
        // prova: o comando pode parar num log · mata: toString gerado pelo record
        LinkBankAccountsCommand comando = new LinkBankAccountsCommand(DONO, CONEXAO, BANCO,
                List.of(externa("test-ext-1", AccountType.CHECKING, "Teste Zuleica", "0042", "987.65")));

        assertThat(comando.toString() + comando.accounts().get(0)).doesNotContain("Zuleica", "0042", "987");
    }

    private static UpdateAccountCommand edicao(String nome, Money abertura) {
        return new UpdateAccountCommand(DONO, MENOR, 0, nome, abertura, null, null, null, null, null, Set.of(), null);
    }

    @Test
    void deve_recusar_a_abertura_de_conta_conectada_e_aceitar_o_resto() {
        // prova: PATCH openingBalance é 409 mesmo com o valor atual · mata: sem a recusa; só quando o valor muda;
        // recusar qualquer PATCH de conta conectada
        AccountView conectada = new AccountView(MENOR, AccountType.CHECKING, "Teste", null, null, brl("10.00"),
                brl("10.00"), null, null, null, AGORA, 0, CONEXAO);
        when(contas.find(DONO, MENOR)).thenReturn(Optional.of(conectada));
        when(contas.update(any(), any())).thenReturn(Optional.of(conectada));

        assertThatThrownBy(() -> servico.update(edicao("Teste Nova", brl("10.00"))))
                .isInstanceOf(ConflitoException.class);
        verify(contas, never()).update(any(), any());
        verifyNoInteractions(trilha);

        assertThat(servico.update(edicao("Teste Nova", null))).isEqualTo(conectada);
    }
}
