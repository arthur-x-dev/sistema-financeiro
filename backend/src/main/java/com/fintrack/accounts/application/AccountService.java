package com.fintrack.accounts.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.CreateAccount;
import com.fintrack.accounts.application.port.in.CreateAccountCommand;
import com.fintrack.accounts.application.port.in.DeleteAccount;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.ListAccounts;
import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.accounts.application.port.in.UpdateAccount;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.application.port.out.InstitutionStore;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.accounts.domain.event.AccountDeleted;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/** As contas da pessoa. A trilha guarda a ação, o id e nomes de campos, nunca valores. */
public final class AccountService
        implements CreateAccount, FindAccount, ListAccounts, UpdateAccount, DeleteAccount, MoveBalance {

    private static final String ENTIDADE = "account";

    private final AccountStore contas;
    private final InstitutionStore instituicoes;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final ApplicationEventPublisher eventos;

    public AccountService(AccountStore contas, InstitutionStore instituicoes, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao, ApplicationEventPublisher eventos) {
        this.contas = Objects.requireNonNull(contas);
        this.instituicoes = Objects.requireNonNull(instituicoes);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.eventos = Objects.requireNonNull(eventos);
    }

    @Override
    public AccountView create(CreateAccountCommand comando) {
        boolean cartao = comando.type() == AccountType.CREDIT_CARD;
        exigirCartao(cartao, comando.creditLimit() != null, "creditLimit");
        exigirCartao(cartao, comando.closingDay() != null, "closingDay");
        exigirCartao(cartao, comando.dueDay() != null, "dueDay");
        exigirLimite(comando.creditLimit(), comando.openingBalance().currency());
        return transacao.execute(status -> criar(comando));
    }

    @Override
    public Optional<AccountView> find(UUID userId, UUID id) {
        return contas.find(userId, id);
    }

    @Override
    public boolean move(UUID userId, UUID accountId, Money delta) {
        return contas.move(userId, accountId, delta, agora());
    }

    @Override
    public Pagina<AccountView> list(UUID userId, AccountType type, PedidoDePagina page) {
        return contas.list(userId, type, page);
    }

    @Override
    public AccountView update(UpdateAccountCommand comando) {
        return transacao.execute(status -> editar(comando));
    }

    @Override
    public void delete(UUID userId, UUID id, String ip) {
        transacao.executeWithoutResult(status -> {
            if (!contas.softDelete(userId, id, agora())) {
                throw new RecursoNaoEncontradoException();
            }
            eventos.publishEvent(new AccountDeleted(userId, id));
            registrar(userId, "ACCOUNT_DELETED", id, ip, null);
        });
    }

    private AccountView criar(CreateAccountCommand comando) {
        exigirInstituicao(comando.institutionId());
        Instant agora = agora();
        AccountView nova = new AccountView(UuidCreator.getTimeOrderedEpoch(agora), comando.type(), comando.name(),
                comando.institutionId(), comando.numberLast4(), comando.openingBalance(), comando.openingBalance(),
                comando.creditLimit(), comando.closingDay(), comando.dueDay(), agora, 0);
        contas.insert(comando.userId(), nova);
        registrar(comando.userId(), "ACCOUNT_CREATED", nova.id(), comando.ip(), null);
        return nova;
    }

    private AccountView editar(UpdateAccountCommand comando) {
        AccountView atual = contas.find(comando.userId(), comando.id())
                .orElseThrow(RecursoNaoEncontradoException::new);
        CurrencyCode moeda = atual.openingBalance().currency();
        if (comando.openingBalance() != null && !comando.openingBalance().currency().equals(moeda)) {
            throw new CampoInvalidoException("openingBalance", "validation.moeda-da-conta");
        }
        boolean cartao = atual.type() == AccountType.CREDIT_CARD;
        exigirCartao(cartao, comando.creditLimit() != null || comando.cleared().contains("creditLimit"),
                "creditLimit");
        exigirCartao(cartao, comando.closingDay() != null || comando.cleared().contains("closingDay"), "closingDay");
        exigirCartao(cartao, comando.dueDay() != null || comando.cleared().contains("dueDay"), "dueDay");
        exigirLimite(comando.creditLimit(), moeda);
        exigirInstituicao(comando.institutionId());
        AccountView gravada = contas.update(comando, agora()).orElseThrow(() -> recusaDe(comando));
        registrar(comando.userId(), "ACCOUNT_UPDATED", comando.id(), comando.ip(),
                Map.of("fields", camposDe(comando)));
        return gravada;
    }

    /** Nada foi gravado: ou a versão ficou para trás, ou a conta foi excluída depois da leitura. */
    private RuntimeException recusaDe(UpdateAccountCommand comando) {
        return contas.find(comando.userId(), comando.id()).isPresent() ? new ConflitoException()
                : new RecursoNaoEncontradoException();
    }

    private void exigirInstituicao(UUID id) {
        if (id != null && !instituicoes.exists(id)) {
            throw new CampoInvalidoException("institutionId", "validation.instituicao");
        }
    }

    private static void exigirCartao(boolean cartao, boolean veio, String campo) {
        if (veio && !cartao) {
            throw new CampoInvalidoException(campo, "validation.so-cartao");
        }
    }

    private static void exigirLimite(Money limite, CurrencyCode moeda) {
        if (limite == null) {
            return;
        }
        if (limite.amount().signum() <= 0) {
            throw new CampoInvalidoException("creditLimit", "validation.limite");
        }
        if (!limite.currency().equals(moeda)) {
            throw new CampoInvalidoException("creditLimit", "validation.moeda-da-conta");
        }
    }

    // o banco guarda microssegundos: sem truncar, o 201 mostraria uma hora que a leitura seguinte não repete
    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private void registrar(UUID ator, String acao, UUID conta, String ip, Map<String, Object> detalhes) {
        trilha.registrar(new EventoDeAuditoria(ator, acao, ENTIDADE, conta, ip, detalhes));
    }

    private static List<String> camposDe(UpdateAccountCommand comando) {
        List<String> campos = new ArrayList<>();
        anotar(campos, "name", comando.name());
        anotar(campos, "openingBalance", comando.openingBalance());
        anotar(campos, "institutionId", comando.institutionId());
        anotar(campos, "numberLast4", comando.numberLast4());
        anotar(campos, "creditLimit", comando.creditLimit());
        anotar(campos, "closingDay", comando.closingDay());
        anotar(campos, "dueDay", comando.dueDay());
        comando.cleared().stream().sorted().forEach(campos::add);
        return campos;
    }

    private static void anotar(List<String> campos, String nome, Object valor) {
        if (valor != null) {
            campos.add(nome);
        }
    }
}
