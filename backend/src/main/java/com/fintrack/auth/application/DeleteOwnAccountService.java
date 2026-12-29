package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.DeleteOwnAccount;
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
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Exclui a conta de quem está autenticado: links de redefinição, marca da conta e sessões caem numa transação. A conta é
 * marcada antes de as sessões serem encerradas, para o login em curso não deixar sessão viva.
 *
 * <p>A senha é conferida com o mesmo orçamento de tentativas da troca de senha, para um access token roubado não ganhar
 * palpites a mais. A contagem é liberada depois do commit e na recusa por conflito, em que a senha estava certa. Se a senha
 * mudar entre a conferência e a marca, {@code users} recusa, e a tentativa conta como erro.
 */
public final class DeleteOwnAccountService implements DeleteOwnAccount {

    static final String ACAO_RECUSA = "ACCOUNT_DELETION_FAILED";
    static final String ACAO_BLOQUEIO = "ACCOUNT_DELETION_BLOCKED";

    private final OwnPassword senhas;
    private final RequestAccountDeletion conta;
    private final PasswordResetTokenStore links;
    private final RefreshTokenStore sessoes;
    private final BloqueioDeLogin bloqueio;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public DeleteOwnAccountService(OwnPassword senhas, RequestAccountDeletion conta, PasswordResetTokenStore links,
            RefreshTokenStore sessoes, BloqueioDeLogin bloqueio, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao) {
        this.senhas = Objects.requireNonNull(senhas);
        this.conta = Objects.requireNonNull(conta);
        this.links = Objects.requireNonNull(links);
        this.sessoes = Objects.requireNonNull(sessoes);
        this.bloqueio = Objects.requireNonNull(bloqueio);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public void delete(DeleteOwnAccountCommand comando) {
        UUID usuario = comando.usuario();
        String chave = "troca-de-senha:" + usuario;
        Reserva reserva = bloqueio.reservar(chave);
        if (!reserva.permitida()) {
            throw new LimiteExcedidoException(reserva.espera());
        }
        VerifiedUser conferido = senhas.check(usuario, comando.currentPassword())
                .orElseThrow(() -> recusar(comando, reserva));
        try {
            transacao.executeWithoutResult(status -> excluir(conferido, comando.ip()));
        } catch (ConflitoException e) {
            bloqueio.liberar(chave);
            throw e;
        }
        bloqueio.liberar(chave);
    }

    private void excluir(VerifiedUser usuario, String ip) {
        Instant agora = clock.instant();
        // os links primeiro: é a ordem de travas do ResetPasswordService
        links.invalidar(usuario.id(), agora);
        conta.request(new RequestAccountDeletionCommand(usuario.id(), usuario.carimbo(), ip));
        sessoes.encerrarSessoes(usuario.id(), agora);
    }

    private SenhaAtualIncorretaException recusar(DeleteOwnAccountCommand comando, Reserva reserva) {
        auditar(ACAO_RECUSA, comando);
        if (reserva.bloqueiaSeFalhar()) {
            auditar(ACAO_BLOQUEIO, comando);
        }
        return new SenhaAtualIncorretaException();
    }

    private void auditar(String acao, DeleteOwnAccountCommand comando) {
        trilha.registrar(new EventoDeAuditoria(comando.usuario(), acao, LoginService.TIPO_DA_ENTIDADE,
                comando.usuario(), comando.ip(), null));
    }
}
