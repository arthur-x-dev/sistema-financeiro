package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.in.RefreshCommand;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.RefreshGravado;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.TokenReutilizadoException;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Renova a sessão trocando o refresh token (ADR-0001 seção 4, D7). Cada token vale uma vez: o segundo uso quer dizer que
 * alguém o copiou, e a família inteira cai (M4 do ADR-0002, sem tolerância a pedido repetido).
 *
 * <p>Tudo roda numa transação, com a família travada no banco. A recusa sai dela como valor e só vira exceção depois do
 * commit: lançada dentro, desfaria a revogação.
 */
public final class RefreshService implements Refresh {

    static final String ACAO_REUSO = "REFRESH_REUSE_DETECTED";

    private final FindActiveUser usuarios;
    private final RefreshTokenStore tokens;
    private final AccessTokenIssuer emissor;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public RefreshService(FindActiveUser usuarios, RefreshTokenStore tokens, AccessTokenIssuer emissor,
            TrilhaDeAuditoria trilha, Clock clock, TransactionOperations transacao) {
        this.usuarios = Objects.requireNonNull(usuarios);
        this.tokens = Objects.requireNonNull(tokens);
        this.emissor = Objects.requireNonNull(emissor);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public LoginResult refresh(RefreshCommand comando) {
        Desfecho desfecho = transacao.execute(status -> decidir(comando));
        if (desfecho.recusa() != null) {
            throw desfecho.recusa();
        }
        return desfecho.sessao();
    }

    private Desfecho decidir(RefreshCommand comando) {
        Optional<RefreshGravado> achado = tokens.travarFamilia(SessaoEmitida.sha256(comando.refreshToken()));
        if (achado.isEmpty()) {
            return Desfecho.recusado();
        }
        RefreshGravado token = achado.get();
        Instant agora = clock.instant();
        if (token.usadoEm() != null) {
            derrubarFamilia(token, agora, comando.ip());
            return new Desfecho(null, new TokenReutilizadoException());
        }
        if (token.revogadoEm() != null || !agora.isBefore(token.expiraEm())) {
            return Desfecho.recusado();
        }
        Optional<VerifiedUser> usuario = usuarios.findActive(token.usuario());
        if (usuario.isEmpty()) {
            return Desfecho.recusado();
        }
        SessaoEmitida nova = SessaoEmitida.para(usuario.get(), token.familia(), token.familiaCriadaEm(), agora, emissor);
        tokens.rotacionar(token.id(), nova.registro());
        return new Desfecho(nova.resultado(), null);
    }

    /** Uma linha na trilha por família derrubada: quem insiste no token usado não a inunda. O ator é desconhecido. */
    private void derrubarFamilia(RefreshGravado token, Instant agora, String ip) {
        if (tokens.revogarFamilia(token.familia(), agora) > 0) {
            trilha.registrar(new EventoDeAuditoria(null, ACAO_REUSO, LoginService.TIPO_DA_ENTIDADE, token.usuario(), ip,
                    null));
        }
    }

    /** A sessão nova ou o motivo da recusa; um dos dois é nulo. */
    private record Desfecho(LoginResult sessao, RuntimeException recusa) {

        static Desfecho recusado() {
            return new Desfecho(null, new NaoAutenticadoException());
        }
    }
}
