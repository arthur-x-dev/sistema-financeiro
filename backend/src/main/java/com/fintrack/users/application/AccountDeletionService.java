package com.fintrack.users.application;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.PurgeDeletedAccounts;
import com.fintrack.users.application.port.in.RequestAccountDeletion;
import com.fintrack.users.application.port.in.RequestAccountDeletionCommand;
import com.fintrack.users.application.port.out.AccountDeletionStore;
import com.fintrack.users.application.port.out.AccountDeletionStore.ContaVencida;
import com.fintrack.users.domain.event.AccountPurging;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/**
 * A exclusão da conta (LGPD): o pedido tira a conta do ar e, passada a carência, o expurgo apaga as linhas dela. A trilha
 * de auditoria fica como está: não tem dado pessoal em claro.
 */
public final class AccountDeletionService implements RequestAccountDeletion, PurgeDeletedAccounts {

    static final String ACAO_PEDIDO = "ACCOUNT_DELETION_REQUESTED";
    static final String ACAO_EXPURGO = "ACCOUNT_PURGED";
    static final String TIPO_DA_ENTIDADE = "user";
    static final Duration CARENCIA = Duration.ofDays(30);
    private static final Logger LOG = LoggerFactory.getLogger(AccountDeletionService.class);

    private final AccountDeletionStore contas;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final ApplicationEventPublisher eventos;

    public AccountDeletionService(AccountDeletionStore contas, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao, ApplicationEventPublisher eventos) {
        this.contas = Objects.requireNonNull(contas);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.eventos = Objects.requireNonNull(eventos);
    }

    @Override
    public void request(RequestAccountDeletionCommand comando) {
        transacao.executeWithoutResult(status -> marcar(comando));
    }

    @Override
    public void purge() {
        Instant ate = clock.instant().minus(CARENCIA);
        contas.vencidas(ate).forEach(usuario -> expurgar(usuario, ate));
    }

    private void marcar(RequestAccountDeletionCommand comando) {
        UUID usuario = comando.usuario();
        // a trava vem antes da conferência: dois administradores saindo juntos não podem contar um com o outro
        contas.travarAdministracao();
        if (contas.deixariaSemAdministrador(usuario)) {
            throw new ConflitoException();
        }
        if (!contas.marcar(usuario, clock.instant().truncatedTo(ChronoUnit.MICROS))) {
            throw new NaoAutenticadoException();
        }
        // depois da marca, que trava a linha: uma redefinição ou troca em curso já terminou e a senha nova aparece aqui
        if (!contas.senhaInalterada(usuario, comando.carimbo())) {
            throw new SenhaAtualIncorretaException();
        }
        contas.apagarExportacoes(usuario);
        trilha.registrar(new EventoDeAuditoria(usuario, ACAO_PEDIDO, TIPO_DA_ENTIDADE, usuario, comando.ip(), null));
    }

    /**
     * Uma transação por conta: a falha de uma desfaz só ela, nem um {@link Error} para a fila, e a rodada seguinte tenta de
     * novo. O log leva só o id: a mensagem da exceção pode ter dado pessoal.
     */
    private void expurgar(UUID usuario, Instant ate) {
        try {
            transacao.executeWithoutResult(status -> contas.travarVencida(usuario, ate).ifPresent(this::apagar));
        } catch (RuntimeException | Error e) {
            LOG.warn("falha ao expurgar a conta {}", usuario);
        }
    }

    private void apagar(ContaVencida conta) {
        eventos.publishEvent(new AccountPurging(conta.id(), conta.emailLivre()));
        contas.apagar(conta.id());
        trilha.registrar(new EventoDeAuditoria(null, ACAO_EXPURGO, TIPO_DA_ENTIDADE, conta.id(), null, null));
    }
}
