package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.categories.application.port.in.LockCategory;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UserProfile;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * As transações da pessoa e o efeito delas no saldo. A trava segue uma ordem só: a categoria, a linha da transação,
 * as contas, pelo id, e por último as tags, na criação e na edição, ou a regra aprendida, na correção. A trilha guarda a ação, o id e nomes de campos, nunca valores nem textos.
 */
public final class TransactionService
        implements CreateTransaction, FindTransaction, UpdateTransaction, DeleteTransaction, CategorizeTransaction {

    private static final String ENTIDADE = "transaction";
    private static final LocalDate PRIMEIRO_DIA = LocalDate.of(1900, 1, 1);
    /** Folga maior que qualquer fuso, para recusar antes de converter o que o {@code LocalDate} não representa. */
    private static final Duration FOLGA_DE_FUSO = Duration.ofDays(2);

    private final TransactionStore transacoes;
    private final FindAccount contas;
    private final MoveBalance saldos;
    private final LockCategory categorias;
    private final Categorizer motor;
    private final LearnCategory aprendizado;
    private final FindProfile perfis;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public TransactionService(TransactionStore transacoes, FindAccount contas, MoveBalance saldos,
            LockCategory categorias, Categorizer motor, LearnCategory aprendizado, FindProfile perfis,
            TrilhaDeAuditoria trilha, Clock clock, TransactionOperations transacao) {
        this.transacoes = Objects.requireNonNull(transacoes);
        this.contas = Objects.requireNonNull(contas);
        this.saldos = Objects.requireNonNull(saldos);
        this.categorias = Objects.requireNonNull(categorias);
        this.motor = Objects.requireNonNull(motor);
        this.aprendizado = Objects.requireNonNull(aprendizado);
        this.perfis = Objects.requireNonNull(perfis);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public Transaction create(CreateTransaction.Command comando) {
        exigirPositivo(comando.amount());
        return transacao.execute(status -> criar(comando));
    }

    @Override
    public Optional<Transaction> find(UUID userId, UUID id) {
        return transacoes.find(userId, id);
    }

    @Override
    public Transaction update(UpdateTransaction.Command comando) {
        if (comando.amount() != null) {
            exigirPositivo(comando.amount());
        }
        return transacao.execute(status -> editar(comando));
    }

    @Override
    public Transaction categorize(CategorizeTransaction.Command comando) {
        return transacao.execute(status -> corrigir(comando));
    }

    @Override
    public void delete(UUID userId, UUID id, String ip) {
        transacao.executeWithoutResult(status -> {
            // o que se desfaz é o que a linha diz na hora de apagar, não o que uma leitura anterior viu
            Transaction apagada = transacoes.softDelete(userId, id, agora())
                    .orElseThrow(RecursoNaoEncontradoException::new);
            if (!saldos.move(userId, apagada.accountId(), desfazer(apagada))) {
                throw new ConflitoException();
            }
            registrar(userId, "TRANSACTION_DELETED", id, ip, null);
        });
    }

    private Transaction criar(CreateTransaction.Command comando) {
        AccountView conta = contaDe(comando.userId(), comando.accountId());
        if (!conta.openingBalance().currency().equals(comando.amount().currency())) {
            throw new CampoInvalidoException("amount", "validation.moeda-da-conta");
        }
        exigirData(comando.userId(), comando.bookedAt());
        if (comando.categoryId() != null) {
            exigirCombinacao(categorias.lock(comando.userId(), comando.categoryId())
                    .orElseThrow(TransactionService::categoriaDesconhecida), comando.direction(), "categoryId");
        }
        UUID categoria = comando.categoryId();
        Transaction.CategorySource origemDaCategoria = Transaction.CategorySource.USER;
        if (categoria == null) {
            Optional<Categorizer.Match> sugerida = sugerir(comando);
            categoria = sugerida.map(Categorizer.Match::categoryId).orElse(null);
            origemDaCategoria = sugerida.map(match -> origemDe(match.source()))
                    .orElse(Transaction.CategorySource.NONE);
        }
        Instant agora = agora();
        Transaction nova = new Transaction(UuidCreator.getTimeOrderedEpoch(agora), comando.accountId(),
                comando.amount(), comando.direction(), Transaction.Status.POSTED, instante(comando.bookedAt()),
                comando.description(), comando.merchantName(), categoria, origemDaCategoria,
                Transaction.Origin.MANUAL, comando.notes(), comando.international(), agora, 0, List.of());
        transacoes.insert(comando.userId(), nova);
        mover(comando.userId(), nova.accountId(), efeito(nova));
        // as tags depois do saldo: vêm depois das contas na ordem de trava
        Transaction criada = comando.tags().isEmpty() ? nova
                : nova.withTags(transacoes.replaceTags(comando.userId(), nova.id(), comando.tags()));
        registrar(comando.userId(), "TRANSACTION_CREATED", nova.id(), comando.ip(), null);
        return criada;
    }

    /** A categoria que as regras dão ao lançamento sem categoria; o motor a segura até o fim da transação. */
    private Optional<Categorizer.Match> sugerir(CreateTransaction.Command comando) {
        Category.Kind tipo = comando.direction() == Direction.DEBIT ? Category.Kind.EXPENSE : Category.Kind.INCOME;
        return motor.categorize(new Categorizer.Text(comando.userId(), comando.merchantName(), comando.description()),
                tipo);
    }

    private static Transaction.CategorySource origemDe(CategoryRule.Source regra) {
        return switch (regra) {
            case USER -> Transaction.CategorySource.RULE;
            case LEARNED -> Transaction.CategorySource.LEARNED;
        };
    }

    private Transaction corrigir(CategorizeTransaction.Command comando) {
        UUID dono = comando.userId();
        Transaction atual = transacoes.find(dono, comando.id()).orElseThrow(RecursoNaoEncontradoException::new);
        if (atual.version() != comando.expectedVersion()) {
            throw new ConflitoException();
        }
        // a categoria antes da linha: quem a está excluindo passa na frente sem que esta correção segure nada
        Category categoria = categorias.lock(dono, comando.categoryId())
                .orElseThrow(TransactionService::categoriaDesconhecida);
        exigirCombinacao(categoria, atual.direction(), "categoryId");
        Transaction corrigida = new Transaction(atual.id(), atual.accountId(), atual.amount(), atual.direction(),
                atual.status(), atual.bookedAt(), atual.description(), atual.merchantName(), comando.categoryId(),
                Transaction.CategorySource.USER, atual.origin(), atual.notes(), atual.international(),
                atual.createdAt(), atual.version(), atual.tags());
        Transaction gravada = transacoes.update(dono, corrigida, comando.expectedVersion(), agora())
                .orElseThrow(() -> recusaDe(dono, comando.id()));
        registrar(dono, "TRANSACTION_UPDATED", comando.id(), comando.ip(), Map.of("fields", List.of("categoryId")));
        // por último: a regra vem depois da linha da transação na ordem de trava
        aprendizado.learn(new LearnCategory.Command(dono, gravada.merchantName(), gravada.description(),
                comando.categoryId(), comando.ip()));
        return gravada;
    }

    private Transaction editar(UpdateTransaction.Command comando) {
        UUID dono = comando.userId();
        Transaction atual = transacoes.find(dono, comando.id()).orElseThrow(RecursoNaoEncontradoException::new);
        if (atual.version() != comando.expectedVersion()) {
            throw new ConflitoException();
        }
        Transaction mudada = aplicar(atual, comando);
        exigirContaEMoeda(dono, atual, mudada, comando.amount() != null);
        if (comando.bookedAt() != null) {
            exigirData(dono, comando.bookedAt());
        }
        if (mudada.categoryId() != null && (comando.categoryId() != null || comando.direction() != null)) {
            travarCategoria(dono, mudada, comando.categoryId() != null);
        }
        Transaction gravada = transacoes.update(dono, mudada, comando.expectedVersion(), agora())
                .orElseThrow(() -> recusaDe(dono, comando.id()));
        moverDiferenca(dono, atual, gravada);
        if (comando.tags() != null) {
            // depois da escrita com versão, que segura a linha, e do saldo
            gravada = gravada.withTags(transacoes.replaceTags(dono, comando.id(), comando.tags()));
        }
        registrar(dono, "TRANSACTION_UPDATED", comando.id(), comando.ip(), Map.of("fields", camposDe(comando)));
        return gravada;
    }

    private void exigirContaEMoeda(UUID dono, Transaction atual, Transaction mudada, boolean veioValor) {
        boolean trocou = !mudada.accountId().equals(atual.accountId());
        // a moeda de uma conta não muda: sem troca, a da transação atual é a dela
        boolean outraMoeda = trocou
                ? !contaDe(dono, mudada.accountId()).openingBalance().currency().equals(mudada.amount().currency())
                : !atual.amount().currency().equals(mudada.amount().currency());
        if (outraMoeda) {
            throw new CampoInvalidoException(veioValor ? "amount" : "accountId", "validation.moeda-da-conta");
        }
    }

    private void travarCategoria(UUID dono, Transaction mudada, boolean veioCategoria) {
        Optional<Category> categoria = categorias.lock(dono, mudada.categoryId());
        if (categoria.isEmpty()) {
            // a que a transação já tinha só some se foi excluída depois da leitura, e a versão mudou junto
            throw veioCategoria ? categoriaDesconhecida() : new ConflitoException();
        }
        exigirCombinacao(categoria.get(), mudada.direction(), veioCategoria ? "categoryId" : "direction");
    }

    private void moverDiferenca(UUID dono, Transaction antes, Transaction depois) {
        if (antes.accountId().equals(depois.accountId())) {
            Money diferenca = efeito(depois).subtract(efeito(antes));
            if (diferenca.amount().signum() != 0) {
                mover(dono, depois.accountId(), diferenca);
            }
            return;
        }
        Money devolvido = desfazer(antes);
        // a ordem do texto é a do banco; o compareTo do UUID compara com sinal
        if (antes.accountId().toString().compareTo(depois.accountId().toString()) < 0) {
            mover(dono, antes.accountId(), devolvido);
            mover(dono, depois.accountId(), efeito(depois));
        } else {
            mover(dono, depois.accountId(), efeito(depois));
            mover(dono, antes.accountId(), devolvido);
        }
    }

    /** Sem linha alterada, a conta foi excluída: a recusa desfaz o que a transação de banco já fez. */
    private void mover(UUID dono, UUID conta, Money delta) {
        if (!saldos.move(dono, conta, delta)) {
            throw contaDesconhecida();
        }
    }

    private AccountView contaDe(UUID dono, UUID conta) {
        return contas.find(dono, conta).orElseThrow(TransactionService::contaDesconhecida);
    }

    /** O dia é o do fuso da pessoa: hoje inteiro vale, mesmo que a hora ainda não tenha chegado. */
    private void exigirData(UUID dono, Instant quando) {
        Instant agora = clock.instant();
        if (quando.isBefore(PRIMEIRO_DIA.atStartOfDay(ZoneOffset.UTC).toInstant().minus(FOLGA_DE_FUSO))
                || quando.isAfter(agora.plus(FOLGA_DE_FUSO))) {
            throw dataRecusada();
        }
        ZoneId fuso = ZoneId.of(perfis.find(dono).map(UserProfile::timezone)
                .orElseThrow(NaoAutenticadoException::new));
        LocalDate dia = LocalDate.ofInstant(quando, fuso);
        if (dia.isBefore(PRIMEIRO_DIA) || dia.isAfter(LocalDate.ofInstant(agora, fuso))) {
            throw dataRecusada();
        }
    }

    private static void exigirCombinacao(Category categoria, Direction sentido, String campo) {
        boolean combina = switch (categoria.kind()) {
            case EXPENSE -> sentido == Direction.DEBIT;
            case INCOME -> sentido == Direction.CREDIT;
            case TRANSFER -> false;
        };
        if (!combina) {
            throw new CampoInvalidoException(campo, "validation.categoria-sentido");
        }
    }

    private static void exigirPositivo(Money valor) {
        if (valor.amount().signum() <= 0) {
            throw new CampoInvalidoException("amount", "validation.valor-positivo");
        }
    }

    private static CampoInvalidoException dataRecusada() {
        return new CampoInvalidoException("bookedAt", "validation.data-lancamento");
    }

    private static CampoInvalidoException contaDesconhecida() {
        return new CampoInvalidoException("accountId", "validation.conta");
    }

    private static CampoInvalidoException categoriaDesconhecida() {
        return new CampoInvalidoException("categoryId", "validation.categoria");
    }

    private RuntimeException recusaDe(UUID dono, UUID id) {
        return transacoes.find(dono, id).isPresent() ? new ConflitoException()
                : new RecursoNaoEncontradoException();
    }

    private static Money efeito(Transaction t) {
        return t.direction().effect(t.amount());
    }

    /** O efeito com o sinal trocado, que tira do saldo o que a transação pôs. */
    private static Money desfazer(Transaction t) {
        Direction contrario = t.direction() == Direction.CREDIT ? Direction.DEBIT : Direction.CREDIT;
        return contrario.effect(t.amount());
    }

    private static Transaction aplicar(Transaction atual, UpdateTransaction.Command c) {
        UUID categoria = c.cleared().contains("categoryId") ? null : ou(c.categoryId(), atual.categoryId());
        Transaction.CategorySource origemDaCategoria = categoria == null ? Transaction.CategorySource.NONE
                : c.categoryId() != null ? Transaction.CategorySource.USER : atual.categorySource();
        return new Transaction(atual.id(), ou(c.accountId(), atual.accountId()), ou(c.amount(), atual.amount()),
                ou(c.direction(), atual.direction()), atual.status(),
                c.bookedAt() == null ? atual.bookedAt() : instante(c.bookedAt()),
                ou(c.description(), atual.description()),
                c.cleared().contains("merchantName") ? null : ou(c.merchantName(), atual.merchantName()),
                categoria, origemDaCategoria, atual.origin(),
                c.cleared().contains("notes") ? null : ou(c.notes(), atual.notes()),
                ou(c.international(), atual.international()), atual.createdAt(), atual.version(), atual.tags());
    }

    private static <T> T ou(T novo, T atual) {
        return novo == null ? atual : novo;
    }

    // o banco guarda microssegundos: sem truncar, o 201 mostraria uma hora que a leitura seguinte não repete
    private static Instant instante(Instant quando) {
        return quando.truncatedTo(ChronoUnit.MICROS);
    }

    private Instant agora() {
        return instante(clock.instant());
    }

    private void registrar(UUID ator, String acao, UUID id, String ip, Map<String, Object> detalhes) {
        trilha.registrar(new EventoDeAuditoria(ator, acao, ENTIDADE, id, ip, detalhes));
    }

    private static List<String> camposDe(UpdateTransaction.Command c) {
        List<String> campos = new ArrayList<>();
        anotar(campos, "accountId", c.accountId());
        anotar(campos, "amount", c.amount());
        anotar(campos, "direction", c.direction());
        anotar(campos, "bookedAt", c.bookedAt());
        anotar(campos, "description", c.description());
        anotar(campos, "merchantName", c.merchantName());
        anotar(campos, "categoryId", c.categoryId());
        anotar(campos, "notes", c.notes());
        anotar(campos, "international", c.international());
        anotar(campos, "tags", c.tags());
        c.cleared().stream().sorted().forEach(campos::add);
        return campos;
    }

    private static void anotar(List<String> campos, String nome, Object valor) {
        if (valor != null) {
            campos.add(nome);
        }
    }
}
