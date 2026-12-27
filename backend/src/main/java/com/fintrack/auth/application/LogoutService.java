package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.Logout;
import com.fintrack.auth.application.port.in.LogoutCommand;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.CacheDeRevogados;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Encerra a sessão do cookie e revoga o access token do pedido, numa transação. O Redis só é avisado depois do commit:
 * ele é o atalho, e o que vale é o que ficou no banco.
 */
public final class LogoutService implements Logout {

    static final String ACAO = "LOGOUT";

    private final RefreshTokenStore tokens;
    private final AccessTokensRevogados revogados;
    private final CacheDeRevogados cache;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public LogoutService(RefreshTokenStore tokens, AccessTokensRevogados revogados, CacheDeRevogados cache,
            TrilhaDeAuditoria trilha, Clock clock, TransactionOperations transacao) {
        this.tokens = Objects.requireNonNull(tokens);
        this.revogados = Objects.requireNonNull(revogados);
        this.cache = Objects.requireNonNull(cache);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public void logout(LogoutCommand comando) {
        try {
            transacao.executeWithoutResult(status -> revogar(comando));
        } catch (DataAccessResourceFailureException | TransientDataAccessException | TransactionException e) {
            throw new ServicoIndisponivelException(e);
        }
        cache.marcar(comando.jti(), comando.expiraEm());
    }

    private void revogar(LogoutCommand comando) {
        boolean encerrou = encerrarSessao(comando) > 0;
        boolean revogou = revogados.gravar(comando.jti(), comando.expiraEm());
        if (encerrou || revogou) {
            trilha.registrar(new EventoDeAuditoria(comando.usuario(), ACAO, LoginService.TIPO_DA_ENTIDADE,
                    comando.usuario(), comando.ip(), null));
        }
    }

    /** Vale qualquer token da família, mesmo já trocado ou vencido, desde que seja de quem pede. */
    private int encerrarSessao(LogoutCommand comando) {
        if (comando.refreshToken() == null) {
            return 0;
        }
        Instant agora = clock.instant();
        return tokens.travarFamilia(TokenOpaco.sha256(comando.refreshToken()))
                .filter(sessao -> sessao.usuario().equals(comando.usuario()))
                .map(sessao -> tokens.encerrarFamilia(sessao.familia(), agora))
                .orElse(0);
    }
}
