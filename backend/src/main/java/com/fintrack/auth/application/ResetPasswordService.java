package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.ResetPassword;
import com.fintrack.auth.application.port.in.ResetPasswordCommand;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.TokenDeRedefinicaoInvalidoException;
import com.fintrack.users.application.port.in.ChangePassword;
import com.fintrack.users.application.port.in.UserContact;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Troca a senha com o token do e-mail e encerra todas as sessões da conta (D8), numa transação; um access token já emitido
 * vale até expirar.
 *
 * <p>A ordem importa. O token é gasto antes do hash da senha, para o inválido não custar um Argon2. A senha muda antes de
 * as sessões caírem: um login em curso com a antiga ou já gravou a sessão, e ela cai aqui, ou vai perceber a troca.
 */
public final class ResetPasswordService implements ResetPassword {

    static final String ACAO = "PASSWORD_RESET";

    private final PasswordResetTokenStore tokens;
    private final ChangePassword senhas;
    private final RefreshTokenStore sessoes;
    private final BloqueioDeLogin bloqueio;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public ResetPasswordService(PasswordResetTokenStore tokens, ChangePassword senhas, RefreshTokenStore sessoes,
            BloqueioDeLogin bloqueio, TrilhaDeAuditoria trilha, Clock clock, TransactionOperations transacao) {
        this.tokens = Objects.requireNonNull(tokens);
        this.senhas = Objects.requireNonNull(senhas);
        this.sessoes = Objects.requireNonNull(sessoes);
        this.bloqueio = Objects.requireNonNull(bloqueio);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public void reset(ResetPasswordCommand comando) {
        UserContact dono = transacao.execute(status -> redefinir(comando));
        // quem provou ser dono da caixa entra já, mesmo que as tentativas erradas tenham bloqueado o e-mail
        bloqueio.liberar(dono.email());
    }

    /** A recusa sai como exceção de dentro da transação: não há nada a preservar, e o token volta a valer. */
    private UserContact redefinir(ResetPasswordCommand comando) {
        Instant agora = clock.instant();
        UUID id = tokens.consumir(TokenOpaco.sha256(comando.token()), agora)
                .orElseThrow(TokenDeRedefinicaoInvalidoException::new);
        UserContact dono = senhas.changePassword(id, comando.password())
                .orElseThrow(TokenDeRedefinicaoInvalidoException::new);
        sessoes.encerrarSessoes(id, agora);
        trilha.registrar(new EventoDeAuditoria(id, ACAO, LoginService.TIPO_DA_ENTIDADE, id, comando.ip(), null));
        return dono;
    }
}
