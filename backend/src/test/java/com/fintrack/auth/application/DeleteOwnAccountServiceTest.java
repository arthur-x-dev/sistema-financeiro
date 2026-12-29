package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.auth.application.port.in.DeleteOwnAccountCommand;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.RequestAccountDeletion;
import com.fintrack.users.application.port.in.RequestAccountDeletionCommand;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0015, excluir a própria conta: a senha atual, a contagem de tentativas e o fim das sessões numa transação. */
@Tag("seguranca")
@Tag("lgpd")
class DeleteOwnAccountServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String SENHA = "test-senha-atual-de-teste-1";
    private static final String IP = "203.0.113.7";
    private static final Instant AGORA = Instant.parse("2026-03-04T05:06:07Z");
    /** A mesma da troca de senha: um só orçamento de palpites por usuário. */
    private static final String CHAVE = "troca-de-senha:" + ANA;

    private final OwnPassword senhas = mock(OwnPassword.class);
    private final RequestAccountDeletion conta = mock(RequestAccountDeletion.class);
    private final PasswordResetTokenStore links = mock(PasswordResetTokenStore.class);
    private final RefreshTokenStore sessoes = mock(RefreshTokenStore.class);
    private final BloqueioDeLogin bloqueio = mock(BloqueioDeLogin.class);
    private final TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);
    private final Runnable inicio = mock(Runnable.class);
    private final Runnable fim = mock(Runnable.class);

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            inicio.run();
            T resposta = acao.doInTransaction(new SimpleTransactionStatus());
            fim.run();
            return resposta;
        }
    };

    private final DeleteOwnAccountService servico = new DeleteOwnAccountService(senhas, conta, links, sessoes, bloqueio,
            trilha, Clock.fixed(AGORA, ZoneOffset.UTC), transacao);

    private void tentativaPermitida(boolean bloqueiaSeFalhar) {
        when(bloqueio.reservar(CHAVE)).thenReturn(new Reserva(Duration.ZERO, bloqueiaSeFalhar));
    }

    private void senhaConfere() {
        when(senhas.check(ANA, SENHA)).thenReturn(Optional.of(new VerifiedUser(ANA, List.of("USER"), "test-carimbo")));
    }

    private static DeleteOwnAccountCommand comando() {
        return new DeleteOwnAccountCommand(ANA, SENHA, IP);
    }

    @Test
    void deve_invalidar_os_links_marcar_a_conta_e_encerrar_as_sessoes_na_mesma_transacao() {
        // prova: a ordem que não deixa sessão viva · mata: encerrar antes de marcar (o login em curso escapa); links
        // deixados; fora da transação; contagem nunca liberada
        tentativaPermitida(false);
        senhaConfere();

        servico.delete(comando());

        InOrder ordem = inOrder(bloqueio, senhas, inicio, links, conta, sessoes, fim);
        ordem.verify(bloqueio).reservar(CHAVE);
        ordem.verify(senhas).check(ANA, SENHA);
        ordem.verify(inicio).run();
        ordem.verify(links).invalidar(ANA, AGORA);
        ordem.verify(conta).request(new RequestAccountDeletionCommand(ANA, "test-carimbo", IP));
        ordem.verify(sessoes).encerrarSessoes(ANA, AGORA);
        ordem.verify(fim).run();
        ordem.verify(bloqueio).liberar(CHAVE);
    }

    @Test
    void deve_recusar_e_auditar_sem_tocar_em_nada_quando_a_senha_esta_errada() {
        // prova: access token roubado não apaga a conta · mata: senha não conferida; falha sem trilha
        tentativaPermitida(false);
        when(senhas.check(ANA, SENHA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        verify(trilha).registrar(new EventoDeAuditoria(ANA, "ACCOUNT_DELETION_FAILED", "user", ANA, IP, null));
        verifyNoInteractions(conta, links, sessoes);
        verify(bloqueio, never()).liberar(any());
    }

    @Test
    void deve_auditar_tambem_o_bloqueio_quando_o_erro_o_atinge() {
        // prova: o bloqueio aparece na trilha · mata: bloqueiaSeFalhar ignorado
        tentativaPermitida(true);
        when(senhas.check(ANA, SENHA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        verify(trilha).registrar(new EventoDeAuditoria(ANA, "ACCOUNT_DELETION_BLOCKED", "user", ANA, IP, null));
    }

    @Test
    void deve_recusar_com_429_sem_conferir_a_senha_quando_as_tentativas_estao_bloqueadas() {
        // prova: não há oráculo de senha sem limite · mata: conferir antes de reservar; reserva ignorada
        when(bloqueio.reservar(CHAVE)).thenReturn(new Reserva(Duration.ofSeconds(60), false));

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(LimiteExcedidoException.class);

        verifyNoInteractions(senhas, conta, links, sessoes);
    }

    @Test
    void deve_deixar_o_conflito_sair_de_dentro_da_transacao_sem_encerrar_sessao() {
        // prova: o 409 desfaz também os links (a transação de verdade desfaz) · mata: exceção engolida
        tentativaPermitida(false);
        senhaConfere();
        org.mockito.Mockito.doThrow(new ConflitoException()).when(conta).request(any());

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(ConflitoException.class);

        verifyNoInteractions(sessoes, fim);
    }

    @Test
    void deve_liberar_a_contagem_quando_a_recusa_e_por_conflito() {
        // prova: o 409 com a senha certa não gasta o orçamento de palpites · mata: liberar só depois do commit
        tentativaPermitida(false);
        senhaConfere();
        org.mockito.Mockito.doThrow(new ConflitoException()).when(conta).request(any());

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(ConflitoException.class);

        verify(bloqueio).liberar(CHAVE);
    }

    @Test
    void deve_contar_como_erro_quando_a_senha_mudou_depois_de_conferida() {
        // prova: como na troca de senha, a senha que já não vale gasta a tentativa · mata: liberar em qualquer recusa;
        // exceção engolida; escrita depois da recusa
        tentativaPermitida(false);
        senhaConfere();
        org.mockito.Mockito.doThrow(new SenhaAtualIncorretaException()).when(conta).request(any());

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        verify(bloqueio, never()).liberar(any());
        verifyNoInteractions(sessoes, fim, trilha);
    }

    @Test
    void deve_manter_a_contagem_quando_outra_falha_vem_depois_da_senha_certa() {
        // prova: só o conflito libera · mata: liberar em finally ou em qualquer RuntimeException
        tentativaPermitida(false);
        senhaConfere();
        org.mockito.Mockito.doThrow(new DataAccessResourceFailureException("test-banco-fora")).when(conta)
                .request(any());

        assertThatThrownBy(() -> servico.delete(comando())).isInstanceOf(DataAccessResourceFailureException.class);

        verify(bloqueio, never()).liberar(any());
    }

    @Test
    void nao_deve_imprimir_a_senha_nem_o_ip_no_comando() {
        // prova: nada sensível por toString · mata: o toString do record
        assertThat(comando().toString()).doesNotContain(SENHA, IP);
    }
}
