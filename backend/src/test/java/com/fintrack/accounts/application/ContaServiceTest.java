package com.fintrack.accounts.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.CreateAccountCommand;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.application.port.out.InstitutionStore;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.accounts.domain.event.AccountDeleted;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/** M-0047: as regras de conta que não moram no SQL, com as portas de saída dubladas. */
class ContaServiceTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T05:06:07Z");
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID BANCO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");

    private final AccountStore contas = mock(AccountStore.class);
    private final InstitutionStore instituicoes = mock(InstitutionStore.class);
    private final TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);
    private final ApplicationEventPublisher eventos = mock(ApplicationEventPublisher.class);
    private final AccountService servico = new AccountService(contas, instituicoes, trilha,
            Clock.fixed(AGORA, ZoneOffset.UTC), TransactionOperations.withoutTransaction(), eventos);

    private static Money brl(String valor) {
        return valor == null ? null : Money.of(valor, "BRL");
    }

    private static CreateAccountCommand criacao(AccountType tipo, UUID instituicao, Money limite, Integer fechamento,
            Integer vencimento) {
        return new CreateAccountCommand(DONO, tipo, "Teste Conta", brl("-10.00"), instituicao, "1234", limite,
                fechamento, vencimento, "203.0.113.7");
    }

    private static AccountView conta(AccountType tipo) {
        return new AccountView(CONTA, tipo, "Teste Conta", null, null, brl("100.00"), brl("100.00"), null, null, null,
                AGORA, 3);
    }

    private EventoDeAuditoria registrado() {
        ArgumentCaptor<EventoDeAuditoria> evento = ArgumentCaptor.forClass(EventoDeAuditoria.class);
        verify(trilha).registrar(evento.capture());
        return evento.getValue();
    }

    private static void recusaNoCampo(Runnable acao, String campo) {
        assertThatThrownBy(acao::run).isInstanceOfSatisfying(CampoInvalidoException.class,
                e -> assertThat(e.campo()).isEqualTo(campo));
    }

    @Test
    void deve_criar_com_o_saldo_igual_a_abertura_versao_zero_e_a_hora_do_relogio() {
        // prova: o que vai para a porta e a trilha sem valor · mata: balance zero; versão 1; Instant.now(); valor ou
        // nome nos detalhes; ação ou entidade trocadas
        when(instituicoes.exists(BANCO)).thenReturn(true);

        AccountView criada = servico.create(criacao(AccountType.CREDIT_CARD, BANCO, brl("500.00"), 1, 31));

        assertThat(criada).isEqualTo(new AccountView(criada.id(), AccountType.CREDIT_CARD, "Teste Conta", BANCO, "1234",
                brl("-10.00"), brl("-10.00"), brl("500.00"), 1, 31, AGORA, 0));
        assertThat(criada.id()).isNotNull();
        verify(contas).insert(DONO, criada);
        EventoDeAuditoria evento = registrado();
        assertThat(evento.ator()).isEqualTo(DONO);
        assertThat(evento.acao()).isEqualTo("ACCOUNT_CREATED");
        assertThat(evento.tipoDaEntidade()).isEqualTo("account");
        assertThat(evento.idDaEntidade()).isEqualTo(criada.id());
        assertThat(evento.ip()).isEqualTo("203.0.113.7");
        assertThat(String.valueOf(evento.detalhes())).doesNotContain("Teste Conta", "10.00", "500", "1234");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"CHECKING, 500.00, -, -, creditLimit", "SAVINGS, -, 5, -, closingDay",
        "CASH, -, -, 5, dueDay", "INVESTMENT, 1.00, -, -, creditLimit", "OTHER, -, 1, -, closingDay",
        "CREDIT_CARD, 0.00, -, -, creditLimit", "CREDIT_CARD, -1.00, -, -, creditLimit"})
    void deve_recusar_o_campo_de_cartao_fora_de_cartao_e_o_limite_que_nao_e_positivo(AccountType tipo, String limite,
            Integer fechamento, Integer vencimento, String campo) {
        // prova: cada campo exclusivo, um a um, e limite > 0 · mata: conferir só creditLimit; `< 0` no lugar de `<= 0`;
        // gravar antes de recusar
        recusaNoCampo(() -> servico.create(criacao(tipo, null, brl(limite), fechamento, vencimento)), campo);

        verifyNoInteractions(contas, trilha);
    }

    @Test
    void deve_recusar_o_limite_noutra_moeda_e_a_instituicao_que_nao_existe() {
        // prova: limite na moeda da conta; id alheio no corpo é 400 · mata: sem conferir a moeda; instituição não
        // conferida (a FK daria 500)
        recusaNoCampo(() -> servico.create(criacao(AccountType.CREDIT_CARD, null, Money.of("5.00", "USD"), null, null)),
                "creditLimit");
        recusaNoCampo(() -> servico.create(criacao(AccountType.CHECKING, BANCO, null, null, null)), "institutionId");

        verifyNoInteractions(contas, trilha);
    }

    private static UpdateAccountCommand edicao(String nome, Money abertura, UUID instituicao, Money limite,
            Integer fechamento, Set<String> limpos) {
        return new UpdateAccountCommand(DONO, CONTA, 3, nome, abertura, instituicao, null, limite, fechamento, null,
                limpos, "203.0.113.7");
    }

    @Test
    void deve_editar_na_hora_do_relogio_e_auditar_so_os_nomes_dos_campos() {
        // prova: os campos enviados e os limpos entram na trilha, sem valor · mata: esquecer os limpos; auditar o nome
        // novo; Instant.now()
        UpdateAccountCommand comando = edicao("Teste Nova", brl("150.00"), null, null, null, Set.of("numberLast4"));
        when(contas.find(DONO, CONTA)).thenReturn(Optional.of(conta(AccountType.CHECKING)));
        when(contas.update(comando, AGORA)).thenReturn(Optional.of(conta(AccountType.CHECKING)));

        assertThat(servico.update(comando)).isEqualTo(conta(AccountType.CHECKING));

        EventoDeAuditoria evento = registrado();
        assertThat(evento.acao()).isEqualTo("ACCOUNT_UPDATED");
        assertThat(evento.idDaEntidade()).isEqualTo(CONTA);
        @SuppressWarnings("unchecked")
        List<String> campos = (List<String>) evento.detalhes().get("fields");
        assertThat(campos).containsExactlyInAnyOrder("name", "openingBalance", "numberLast4");
        assertThat(evento.detalhes()).containsOnlyKeys("fields");
    }

    @Test
    void deve_recusar_a_edicao_que_muda_a_moeda_o_campo_de_cartao_ou_a_instituicao_sem_gravar() {
        // prova: as regras da criação valem no PATCH contra o que está gravado · mata: validar só na criação; aceitar
        // {"closingDay": null} em conta corrente
        when(contas.find(DONO, CONTA)).thenReturn(Optional.of(conta(AccountType.CHECKING)));

        recusaNoCampo(() -> servico.update(edicao(null, Money.of("1.00", "USD"), null, null, null, Set.of())),
                "openingBalance");
        recusaNoCampo(() -> servico.update(edicao(null, null, null, brl("1.00"), null, Set.of())), "creditLimit");
        recusaNoCampo(() -> servico.update(edicao(null, null, null, null, 5, Set.of())), "closingDay");
        recusaNoCampo(() -> servico.update(edicao(null, null, null, null, null, Set.of("dueDay"))), "dueDay");
        recusaNoCampo(() -> servico.update(edicao(null, null, BANCO, null, null, Set.of())), "institutionId");

        verify(contas, never()).update(any(), any());
        verifyNoInteractions(trilha);
    }

    @Test
    void deve_responder_404_sem_gravar_quando_a_conta_nao_e_de_quem_pede() {
        // prova: id alheio no caminho é 404, mesmo com versão velha · mata: 409 para conta que não se vê
        when(contas.find(DONO, CONTA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.update(edicao("Teste", null, null, null, null, Set.of())))
                .isInstanceOf(RecursoNaoEncontradoException.class);

        verifyNoInteractions(trilha);
    }

    @Test
    void deve_distinguir_a_versao_velha_da_conta_excluida_no_meio_quando_nada_e_gravado() {
        // prova: conta ainda visível é 409, excluída entre a leitura e a escrita é 404 · mata: sempre 409; sempre 404
        when(contas.find(DONO, CONTA)).thenReturn(Optional.of(conta(AccountType.CHECKING)));
        when(contas.update(any(), eq(AGORA))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.update(edicao("Teste", null, null, null, null, Set.of())))
                .isInstanceOf(ConflitoException.class);

        when(contas.find(DONO, CONTA)).thenReturn(Optional.of(conta(AccountType.CHECKING)), Optional.empty());

        assertThatThrownBy(() -> servico.update(edicao("Teste", null, null, null, null, Set.of())))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        verifyNoInteractions(trilha);
    }

    @Test
    void deve_publicar_a_exclusao_e_auditar_so_quando_algo_foi_excluido() {
        // prova: o evento da D9 e a segunda vez em 404 · mata: evento antes de saber se excluiu; delete sem evento
        when(contas.softDelete(DONO, CONTA, AGORA)).thenReturn(true, false);

        servico.delete(DONO, CONTA, "203.0.113.7");

        verify(eventos).publishEvent((Object) new AccountDeleted(DONO, CONTA));
        assertThat(registrado().acao()).isEqualTo("ACCOUNT_DELETED");

        assertThatThrownBy(() -> servico.delete(DONO, CONTA, "203.0.113.7"))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        verify(eventos).publishEvent((Object) new AccountDeleted(DONO, CONTA));
    }
}
