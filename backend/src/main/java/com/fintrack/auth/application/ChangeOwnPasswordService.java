package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.ChangeOwnPassword;
import com.fintrack.auth.application.port.in.ChangeOwnPasswordCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Troca a senha de quem está autenticado, encerra todas as sessões e os links de redefinição e abre uma sessão nova, numa
 * transação: não existe senha trocada com sessão antiga viva. O cookie não chega a esta rota, então não há como poupar a
 * sessão atual; quem pediu continua dentro pela nova.
 *
 * <p>Os links são invalidados antes de a senha mudar: é a ordem de travas do {@link ResetPasswordService}, e a inversa daria
 * deadlock com ele. As tentativas são contadas por usuário, à parte das do login, para quem roubou um access token não
 * trancar o dono do lado de fora.
 */
public final class ChangeOwnPasswordService implements ChangeOwnPassword {

    static final String ACAO_SUCESSO = "PASSWORD_CHANGED";
    static final String ACAO_RECUSA = "PASSWORD_CHANGE_FAILED";
    static final String ACAO_BLOQUEIO = "PASSWORD_CHANGE_BLOCKED";

    private final OwnPassword senhas;
    private final PasswordResetTokenStore links;
    private final RefreshTokenStore sessoes;
    private final AccessTokenIssuer emissor;
    private final BloqueioDeLogin bloqueio;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public ChangeOwnPasswordService(OwnPassword senhas, PasswordResetTokenStore links, RefreshTokenStore sessoes,
            AccessTokenIssuer emissor, BloqueioDeLogin bloqueio, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao) {
        this.senhas = Objects.requireNonNull(senhas);
        this.links = Objects.requireNonNull(links);
        this.sessoes = Objects.requireNonNull(sessoes);
        this.emissor = Objects.requireNonNull(emissor);
        this.bloqueio = Objects.requireNonNull(bloqueio);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public LoginResult change(ChangeOwnPasswordCommand comando) {
        String chave = "troca-de-senha:" + comando.usuario();
        Reserva reserva = bloqueio.reservar(chave);
        if (!reserva.permitida()) {
            throw new LimiteExcedidoException(reserva.espera());
        }
        VerifiedUser conferido = senhas.check(comando.usuario(), comando.currentPassword())
                .orElseThrow(() -> recusar(comando, reserva));
        LoginResult sessao = transacao.execute(status -> trocar(conferido, comando));
        bloqueio.liberar(chave);
        return sessao;
    }

    private SenhaAtualIncorretaException recusar(ChangeOwnPasswordCommand comando, Reserva reserva) {
        auditar(ACAO_RECUSA, comando);
        if (reserva.bloqueiaSeFalhar()) {
            auditar(ACAO_BLOQUEIO, comando);
        }
        return new SenhaAtualIncorretaException();
    }

    private LoginResult trocar(VerifiedUser usuario, ChangeOwnPasswordCommand comando) {
        Instant agora = clock.instant();
        links.invalidar(usuario.id(), agora);
        if (!senhas.replace(usuario, comando.newPassword())) {
            // outra troca ou redefinição chegou antes: lançada aqui dentro, desfaz também os links
            throw new SenhaAtualIncorretaException();
        }
        sessoes.encerrarSessoes(usuario.id(), agora);
        SessaoEmitida nova = SessaoEmitida.para(usuario, UUID.randomUUID(), agora, agora, emissor);
        sessoes.inserir(nova.registro());
        auditar(ACAO_SUCESSO, comando);
        return nova.resultado();
    }

    private void auditar(String acao, ChangeOwnPasswordCommand comando) {
        trilha.registrar(new EventoDeAuditoria(comando.usuario(), acao, LoginService.TIPO_DA_ENTIDADE,
                comando.usuario(), comando.ip(), null));
    }
}
