package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.ForgotPasswordCommand;
import com.fintrack.auth.application.port.in.RequestPasswordReset;
import com.fintrack.auth.application.port.out.AvisoDeRedefinicao;
import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.users.application.port.in.FindActiveUserByEmail;
import com.fintrack.users.application.port.in.UserContact;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * O pedido do link de redefinição. Na thread de quem pede só rodam os limites, que valem para qualquer e-mail; procurar a
 * conta, gravar e enviar ficam para o executor, e assim nem a resposta nem o tempo dela dizem se a conta existe.
 *
 * <p>O e-mail sai depois do commit e sem reenvio: do token só o hash é guardado. Se o envio falha, fica uma linha na
 * trilha e a pessoa pede de novo.
 */
public final class ForgotPasswordService implements RequestPasswordReset {

    static final String ACAO_PEDIDO = "PASSWORD_RESET_REQUESTED";
    static final String ACAO_FALHA_NO_ENVIO = "PASSWORD_RESET_EMAIL_FAILED";
    static final Duration VALIDADE = Duration.ofMinutes(30);

    private static final Logger LOG = LoggerFactory.getLogger(ForgotPasswordService.class);

    private final LimiteDeTaxa limite;
    private final Executor executor;
    private final FindActiveUserByEmail usuarios;
    private final PasswordResetTokenStore tokens;
    private final AvisoDeRedefinicao aviso;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public ForgotPasswordService(LimiteDeTaxa limite, Executor executor, FindActiveUserByEmail usuarios,
            PasswordResetTokenStore tokens, AvisoDeRedefinicao aviso, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao) {
        this.limite = Objects.requireNonNull(limite);
        this.executor = Objects.requireNonNull(executor);
        this.usuarios = Objects.requireNonNull(usuarios);
        this.tokens = Objects.requireNonNull(tokens);
        this.aviso = Objects.requireNonNull(aviso);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public void request(ForgotPasswordCommand comando) {
        // o IP primeiro: quem já o estourou não gasta a cota de um e-mail alheio
        exigir(Cota.ESQUECI_POR_IP, comando.ip());
        exigir(Cota.ESQUECI_POR_EMAIL, comando.email());
        try {
            executor.execute(() -> atender(comando));
        } catch (RejectedExecutionException e) {
            LOG.warn("pedido de redefinicao de senha descartado: a fila de envio esta cheia");
        }
    }

    private void exigir(Cota cota, String chave) {
        limite.consumir(cota, chave).ifPresent(espera -> {
            throw new LimiteExcedidoException(espera);
        });
    }

    /** Ninguém espera por esta tarefa: o que falhar aqui só aparece no log, e sem a mensagem, que pode trazer o e-mail. */
    private void atender(ForgotPasswordCommand comando) {
        try {
            usuarios.findActiveByEmail(comando.email()).ifPresent(usuario -> emitir(usuario, comando.ip()));
        } catch (RuntimeException e) {
            LOG.error("pedido de redefinicao de senha nao atendido ({})", e.getClass().getName());
        }
    }

    private void emitir(UserContact usuario, String ip) {
        String token = TokenOpaco.novo();
        Instant agora = clock.instant();
        NovoTokenDeReset novo = new NovoTokenDeReset(UuidCreator.getTimeOrderedEpoch(agora), usuario.id(),
                TokenOpaco.sha256(token), agora, agora.plus(VALIDADE));
        transacao.executeWithoutResult(status -> {
            tokens.substituir(novo);
            auditar(ACAO_PEDIDO, usuario.id(), ip);
        });
        try {
            aviso.enviar(usuario.email(), token);
        } catch (RuntimeException e) {
            LOG.warn("e-mail de redefinicao de senha nao enviado ({})", e.getClass().getName());
            auditar(ACAO_FALHA_NO_ENVIO, usuario.id(), ip);
        }
    }

    /** Sem ator: quem pede ainda não provou ser o dono da conta. */
    private void auditar(String acao, UUID usuario, String ip) {
        trilha.registrar(new EventoDeAuditoria(null, acao, LoginService.TIPO_DA_ENTIDADE, usuario, ip, null));
    }
}
