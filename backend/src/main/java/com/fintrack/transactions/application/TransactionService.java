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
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.PostDueTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transfer;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UserProfile;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * As transações da pessoa e o efeito delas no saldo. A trava segue uma ordem só: a categoria, a linha da transação,
 * as contas, pelo id, e por último as tags, na criação e na edição, ou a regra aprendida, na correção. A trilha guarda a
 * ação, o id e nomes de campos, nunca valores nem textos.
 *
 * <p>Só a efetivada mexe no saldo. O que nasce pendente, e a troca de conta de uma pendente, ainda movem zero na conta,
 * que assim é travada e conferida: sem isso a exclusão dela passaria ao lado.
 *
 * <p>Toda transação nova vai também ao outbox, na mesma transação de banco. Na que veio de fora ({@code origin} que não é
 * {@code MANUAL}) a pessoa só muda nota, tags e categoria: o resto é de quem a mandou.
 *
 * <p>A transferência é um par de linhas com o mesmo grupo: na criação as duas são inseridas antes das contas; na
 * exclusão as duas são travadas pelo id, seja qual for a perna pedida, e só então as contas.
 */
public final class TransactionService
        implements CreateTransaction, CreateTransfer, FindTransaction, UpdateTransaction, DeleteTransaction,
        CategorizeTransaction, PostDueTransactions {

    private static final Logger LOG = LoggerFactory.getLogger(TransactionService.class);
    private static final String ENTIDADE = "transaction";
    /** «Transferência», a categoria de sistema da V11: não se exclui, e por isso não se trava. */
    static final UUID CATEGORIA_DE_TRANSFERENCIA = UUID.fromString("01940000-0000-7000-8000-000000000017");
    private static final LocalDate PRIMEIRO_DIA = LocalDate.of(1900, 1, 1);
    /** Folga maior que qualquer fuso, para recusar antes de converter o que o {@code LocalDate} não representa. */
    private static final Duration FOLGA_DE_FUSO = Duration.ofDays(2);
    private static final int ANOS_ADIANTE = 5;
    private static final int LOTE = 100;

    private final TransactionStore transacoes;
    private final FindAccount contas;
    private final MoveBalance saldos;
    private final LockCategory categorias;
    private final Categorizer motor;
    private final LearnCategory aprendizado;
    private final FindProfile perfis;
    private final TrilhaDeAuditoria trilha;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionOperations transacao;

    public TransactionService(TransactionStore transacoes, FindAccount contas, MoveBalance saldos,
            LockCategory categorias, Categorizer motor, LearnCategory aprendizado, FindProfile perfis,
            TrilhaDeAuditoria trilha, Outbox outbox, Clock clock, TransactionOperations transacao) {
        this.transacoes = Objects.requireNonNull(transacoes);
        this.contas = Objects.requireNonNull(contas);
        this.saldos = Objects.requireNonNull(saldos);
        this.categorias = Objects.requireNonNull(categorias);
        this.motor = Objects.requireNonNull(motor);
        this.aprendizado = Objects.requireNonNull(aprendizado);
        this.perfis = Objects.requireNonNull(perfis);
        this.trilha = Objects.requireNonNull(trilha);
        this.outbox = Objects.requireNonNull(outbox);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public Transaction create(CreateTransaction.Command comando) {
        exigirPositivo(comando.amount());
        return transacao.execute(status -> criar(comando));
    }

    @Override
    public Transfer transfer(CreateTransfer.Command comando) {
        exigirPositivo(comando.amount());
        return transacao.execute(status -> transferir(comando));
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
            // sem trava: só para saber se há um par, e o grupo de uma linha não muda
            UUID grupo = transacoes.find(userId, id).orElseThrow(RecursoNaoEncontradoException::new)
                    .transferGroupId();
            if (grupo == null) {
                apagar(userId, id, ip);
            } else {
                apagarPar(userId, grupo, ip);
            }
        });
    }

    @Override
    public int postDue() {
        Instant agora = agora();
        // nenhum fuso começa o dia de amanhã depois disto; o corte de cada dono é o do update
        Instant corte = agora.plus(FOLGA_DE_FUSO);
        int efetivadas = 0;
        TransactionStore.Pending ultima = null;
        List<TransactionStore.Pending> lote;
        do {
            lote = transacoes.findPending(corte, ultima, LOTE);
            for (TransactionStore.Pending pendente : lote) {
                if (efetivarSozinha(pendente, agora)) {
                    efetivadas++;
                }
                // a posição avança também sobre a que falhou: ela não segura as de trás
                ultima = pendente;
            }
        } while (lote.size() == LOTE);
        return efetivadas;
    }

    /** Uma transação de banco por item: a falha desfaz só ele, e nem um {@code Error} para a rodada. */
    private boolean efetivarSozinha(TransactionStore.Pending pendente, Instant agora) {
        try {
            return Boolean.TRUE.equals(transacao.execute(status -> efetivar(pendente, agora)));
        } catch (RuntimeException | Error e) {
            // só o tipo: a mensagem do banco pode trazer o valor ou o texto da pessoa
            LOG.warn("Falha ao efetivar a transacao {} ({}); fica para a proxima rodada", pendente.id(),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean efetivar(TransactionStore.Pending pendente, Instant agora) {
        UUID dono = pendente.userId();
        Optional<UserProfile> perfil = perfis.find(dono);
        if (perfil.isEmpty()) {
            return false;
        }
        ZoneId fuso = ZoneId.of(perfil.get().timezone());
        Instant amanha = LocalDate.ofInstant(agora, fuso).plusDays(1).atStartOfDay(fuso).toInstant();
        Optional<Transaction> efetivada = transacoes.post(dono, pendente.id(), amanha, agora);
        if (efetivada.isEmpty()) {
            return false;
        }
        // a linha antes da conta, e o saldo pelo que a linha diz agora
        mover(dono, efetivada.get().accountId(), efeito(efetivada.get()));
        registrar(null, "TRANSACTION_POSTED", pendente.id(), null, null);
        return true;
    }

    private void apagar(UUID userId, UUID id, String ip) {
        // o que se desfaz é o que a linha diz na hora de apagar, não o que uma leitura anterior viu
        Transaction apagada = excluirLinha(userId, id);
        devolver(userId, apagada);
        registrar(userId, "TRANSACTION_DELETED", id, ip, null);
    }

    private void apagarPar(UUID userId, UUID grupo, String ip) {
        List<Transaction> pernas = transacoes.findTransfer(userId, grupo);
        if (pernas.size() != 2) {
            throw new RecursoNaoEncontradoException();
        }
        // as duas linhas pelo id, e não a pedida primeiro: o pedido pela outra perna esperaria em cruz
        List<Transaction> apagadas = pernas.stream()
                .map(Transaction::id)
                .sorted(TransactionService::naOrdemDoBanco)
                .map(id -> excluirLinha(userId, id))
                .toList();
        apagadas.stream()
                .sorted((a, b) -> naOrdemDoBanco(a.accountId(), b.accountId()))
                .forEach(perna -> devolver(userId, perna));
        apagadas.forEach(perna -> registrar(userId, "TRANSACTION_DELETED", perna.id(), ip, null));
    }

    private Transaction excluirLinha(UUID userId, UUID id) {
        return transacoes.softDelete(userId, id, agora()).orElseThrow(RecursoNaoEncontradoException::new);
    }

    private void devolver(UUID userId, Transaction apagada) {
        // a pendente nunca entrou no saldo
        if (apagada.status() != Transaction.Status.POSTED) {
            return;
        }
        if (!saldos.move(userId, apagada.accountId(), desfazer(apagada))) {
            throw new ConflitoException();
        }
    }

    private Transfer transferir(CreateTransfer.Command comando) {
        exigirContas(comando);
        exigirDataDeTransferencia(comando.userId(), comando.bookedAt());
        Instant agora = agora();
        UUID grupo = UuidCreator.getTimeOrderedEpoch(agora);
        Transaction debito = perna(comando, comando.fromAccountId(), Direction.DEBIT, grupo, agora);
        Transaction credito = perna(comando, comando.toAccountId(), Direction.CREDIT, grupo, agora);
        // as duas linhas antes das contas, e as contas pelo id, nunca na direção da transferência
        transacoes.insert(comando.userId(), debito);
        transacoes.insert(comando.userId(), credito);
        if (naOrdemDoBanco(debito.accountId(), credito.accountId()) < 0) {
            mover(comando.userId(), debito, "fromAccountId");
            mover(comando.userId(), credito, "toAccountId");
        } else {
            mover(comando.userId(), credito, "toAccountId");
            mover(comando.userId(), debito, "fromAccountId");
        }
        registrar(comando.userId(), "TRANSACTION_CREATED", debito.id(), comando.ip(), null);
        registrar(comando.userId(), "TRANSACTION_CREATED", credito.id(), comando.ip(), null);
        outbox.append(criada(comando.userId(), debito));
        outbox.append(criada(comando.userId(), credito));
        return new Transfer(grupo, debito, credito);
    }

    private void exigirContas(CreateTransfer.Command comando) {
        AccountView origem = contas.find(comando.userId(), comando.fromAccountId())
                .orElseThrow(() -> new CampoInvalidoException("fromAccountId", "validation.conta"));
        AccountView destino = contas.find(comando.userId(), comando.toAccountId())
                .orElseThrow(() -> new CampoInvalidoException("toAccountId", "validation.conta"));
        if (comando.fromAccountId().equals(comando.toAccountId())) {
            throw new CampoInvalidoException("toAccountId", "validation.contas-iguais");
        }
        if (!origem.openingBalance().currency().equals(comando.amount().currency())) {
            throw new CampoInvalidoException("amount", "validation.moeda-da-conta");
        }
        if (!destino.openingBalance().currency().equals(comando.amount().currency())) {
            throw new CampoInvalidoException("toAccountId", "validation.moeda-do-destino");
        }
    }

    /** Sem consultar o motor: a categoria de uma perna é sempre a de transferência. */
    private static Transaction perna(CreateTransfer.Command comando, UUID conta, Direction sentido, UUID grupo,
            Instant agora) {
        return new Transaction(UuidCreator.getTimeOrderedEpoch(agora), conta, comando.amount(), sentido,
                Transaction.Status.POSTED, instante(comando.bookedAt()), comando.description(), null,
                CATEGORIA_DE_TRANSFERENCIA, Transaction.CategorySource.USER, Transaction.Origin.MANUAL, null, false,
                agora, 0, List.of(), grupo, null, null);
    }

    private void mover(UUID dono, Transaction perna, String campo) {
        if (!saldos.move(dono, perna.accountId(), efeito(perna))) {
            throw new CampoInvalidoException(campo, "validation.conta");
        }
    }

    private Transaction criar(CreateTransaction.Command comando) {
        AccountView conta = contaDe(comando.userId(), comando.accountId());
        if (!conta.openingBalance().currency().equals(comando.amount().currency())) {
            throw new CampoInvalidoException("amount", "validation.moeda-da-conta");
        }
        List<Money> valores = valoresDe(comando);
        Calendario calendario = calendarioDe(comando.userId());
        exigirData(calendario, comando.bookedAt(), calendario.hoje().plusYears(ANOS_ADIANTE),
                "validation.data-lancamento");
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
        List<Transaction> novas = inserir(comando, valores, calendario, categoria, origemDaCategoria);
        // a conta uma vez, mesmo sem nada a somar, que a trava e confere que vive
        mover(comando.userId(), comando.accountId(), novas.stream().map(TransactionService::noSaldo)
                .reduce(zero(comando.amount()), Money::add));
        // as tags depois do saldo: vêm depois das contas na ordem de trava
        List<Transaction> criadas = comando.tags().isEmpty() ? novas
                : novas.stream()
                        .map(t -> t.withTags(transacoes.replaceTags(comando.userId(), t.id(), comando.tags())))
                        .toList();
        // a ocorrência quem cria é o sistema
        UUID ator = comando.occurrence() == null ? comando.userId() : null;
        criadas.forEach(t -> registrar(ator, "TRANSACTION_CREATED", t.id(), comando.ip(), null));
        criadas.forEach(t -> outbox.append(criada(comando.userId(), t)));
        return criadas.get(0);
    }

    /** O valor de cada linha: o total dividido entre as parcelas, nenhuma delas zero. */
    private static List<Money> valoresDe(CreateTransaction.Command comando) {
        if (comando.installments() == null) {
            return List.of(comando.amount());
        }
        List<Money> valores = comando.amount().split(comando.installments());
        // a última é a menor: a sobra fica na primeira
        if (valores.get(valores.size() - 1).amount().signum() == 0) {
            throw new CampoInvalidoException("amount", "validation.valor-por-parcela");
        }
        return valores;
    }

    private List<Transaction> inserir(CreateTransaction.Command comando, List<Money> valores, Calendario calendario,
            UUID categoria, Transaction.CategorySource origemDaCategoria) {
        Instant agora = agora();
        UUID grupo = comando.installments() == null ? null : UuidCreator.getTimeOrderedEpoch(agora);
        Instant primeira = instante(comando.bookedAt());
        LocalDateTime local = LocalDateTime.ofInstant(primeira, calendario.fuso());
        List<Transaction> novas = new ArrayList<>(valores.size());
        for (int i = 0; i < valores.size(); i++) {
            // sempre a partir da primeira, para o dia 31 não grudar no menor; a primeira é o instante enviado
            Instant quando = i == 0 ? primeira : local.plusMonths(i).atZone(calendario.fuso()).toInstant();
            Transaction nova = new Transaction(UuidCreator.getTimeOrderedEpoch(agora), comando.accountId(),
                    valores.get(i), comando.direction(), calendario.estadoEm(quando), quando, comando.description(),
                    comando.merchantName(), categoria, origemDaCategoria, Transaction.Origin.MANUAL, comando.notes(),
                    comando.international(), agora, 0, List.of(), null,
                    grupo == null ? null : new Transaction.Installment(grupo, i + 1, valores.size()),
                    comando.occurrence());
            transacoes.insert(comando.userId(), nova);
            novas.add(nova);
        }
        return novas;
    }

    /** A categoria que as regras dão ao lançamento sem categoria; o motor a segura até o fim da transação. */
    private Optional<Categorizer.Match> sugerir(CreateTransaction.Command comando) {
        Category.Kind tipo = comando.direction() == Direction.DEBIT ? Category.Kind.EXPENSE : Category.Kind.INCOME;
        return motor.categorize(new Categorizer.Text(comando.userId(), comando.merchantName(), comando.description()),
                tipo);
    }

    static Transaction.CategorySource origemDe(CategoryRule.Source regra) {
        return switch (regra) {
            case USER -> Transaction.CategorySource.RULE;
            case LEARNED -> Transaction.CategorySource.LEARNED;
        };
    }

    private Transaction corrigir(CategorizeTransaction.Command comando) {
        UUID dono = comando.userId();
        Transaction atual = transacoes.find(dono, comando.id()).orElseThrow(RecursoNaoEncontradoException::new);
        if (atual.version() != comando.expectedVersion() || atual.transferGroupId() != null) {
            throw new ConflitoException();
        }
        // a categoria antes da linha: quem a está excluindo passa na frente sem que esta correção segure nada
        Category categoria = categorias.lock(dono, comando.categoryId())
                .orElseThrow(TransactionService::categoriaDesconhecida);
        // na que veio de fora, é pela categoria que a pessoa marca a transferência entre as próprias contas
        boolean transferencia = atual.origin() != Transaction.Origin.MANUAL
                && categoria.kind() == Category.Kind.TRANSFER;
        if (!transferencia) {
            exigirCombinacao(categoria, atual.direction(), "categoryId");
        }
        Transaction corrigida = new Transaction(atual.id(), atual.accountId(), atual.amount(), atual.direction(),
                atual.status(), atual.bookedAt(), atual.description(), atual.merchantName(), comando.categoryId(),
                Transaction.CategorySource.USER, atual.origin(), atual.notes(), atual.international(),
                atual.createdAt(), atual.version(), atual.tags(), atual.transferGroupId(), atual.installment(),
                atual.occurrence());
        Transaction gravada = transacoes.update(dono, corrigida, comando.expectedVersion(), agora())
                .orElseThrow(() -> recusaDe(dono, comando.id()));
        registrar(dono, "TRANSACTION_UPDATED", comando.id(), comando.ip(), Map.of("fields", List.of("categoryId")));
        // por último: a regra vem depois da linha da transação na ordem de trava
        if (!transferencia) {
            aprendizado.learn(new LearnCategory.Command(dono, gravada.merchantName(), gravada.description(),
                    comando.categoryId(), comando.ip()));
        }
        return gravada;
    }

    private Transaction editar(UpdateTransaction.Command comando) {
        UUID dono = comando.userId();
        Transaction atual = transacoes.find(dono, comando.id()).orElseThrow(RecursoNaoEncontradoException::new);
        if (atual.version() != comando.expectedVersion()) {
            throw new ConflitoException();
        }
        boolean soAnota = atual.transferGroupId() != null || atual.origin() != Transaction.Origin.MANUAL;
        if (soAnota && !soNotaETags(comando)) {
            throw new ConflitoException();
        }
        Transaction mudada = aplicar(atual, comando);
        exigirContaEMoeda(dono, atual, mudada, comando.amount() != null);
        if (comando.bookedAt() != null) {
            // o estado só se recalcula quando a data vem: quem efetiva a vencida é o job
            Calendario calendario = calendarioDe(dono);
            exigirData(calendario, comando.bookedAt(), calendario.hoje().plusYears(ANOS_ADIANTE),
                    "validation.data-lancamento");
            mudada = mudada.withStatus(calendario.estadoEm(mudada.bookedAt()));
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

    /** Desfaz o efeito antigo, se havia, e aplica o novo, se houver, uma vez. */
    private void moverDiferenca(UUID dono, Transaction antes, Transaction depois) {
        if (antes.accountId().equals(depois.accountId())) {
            Money diferenca = noSaldo(depois).subtract(noSaldo(antes));
            if (diferenca.amount().signum() != 0) {
                mover(dono, depois.accountId(), diferenca);
            }
            return;
        }
        boolean devolve = antes.status() == Transaction.Status.POSTED;
        boolean origemPrimeiro = naOrdemDoBanco(antes.accountId(), depois.accountId()) < 0;
        if (devolve && origemPrimeiro) {
            mover(dono, antes.accountId(), desfazer(antes));
        }
        // a conta nova sempre, mesmo sem nada a somar, que a trava e confere que vive
        mover(dono, depois.accountId(), noSaldo(depois));
        if (devolve && !origemPrimeiro) {
            mover(dono, antes.accountId(), desfazer(antes));
        }
    }

    /** A ordem do texto é a do banco; o {@code compareTo} do UUID compara com sinal. */
    private static int naOrdemDoBanco(UUID um, UUID outro) {
        return um.toString().compareTo(outro.toString());
    }

    /** O que se edita numa perna ou numa importada: campo presente conta, mesmo igual ao atual. */
    private static boolean soNotaETags(UpdateTransaction.Command c) {
        return camposDe(c).stream().allMatch(campo -> campo.equals("notes") || campo.equals("tags"));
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

    /** O fuso da pessoa e o dia de hoje nele. */
    private record Calendario(ZoneId fuso, LocalDate hoje) {

        /** Por dia: hoje inteiro é efetivado, mesmo que a hora ainda não tenha chegado. */
        Transaction.Status estadoEm(Instant quando) {
            return LocalDate.ofInstant(quando, fuso).isAfter(hoje) ? Transaction.Status.PENDING
                    : Transaction.Status.POSTED;
        }
    }

    private Calendario calendarioDe(UUID dono) {
        ZoneId fuso = ZoneId.of(perfis.find(dono).map(UserProfile::timezone)
                .orElseThrow(NaoAutenticadoException::new));
        return new Calendario(fuso, LocalDate.ofInstant(clock.instant(), fuso));
    }

    private void exigirDataDeTransferencia(UUID dono, Instant quando) {
        Calendario calendario = calendarioDe(dono);
        exigirData(calendario, quando, calendario.hoje(), "validation.data-transferencia");
    }

    /** O intervalo é de dias no fuso, de 1900 até {@code ultimo}. */
    private static void exigirData(Calendario calendario, Instant quando, LocalDate ultimo, String chave) {
        if (quando.isBefore(PRIMEIRO_DIA.atStartOfDay(ZoneOffset.UTC).toInstant().minus(FOLGA_DE_FUSO))
                || quando.isAfter(ultimo.atStartOfDay(ZoneOffset.UTC).toInstant().plus(FOLGA_DE_FUSO))) {
            throw new CampoInvalidoException("bookedAt", chave);
        }
        LocalDate dia = LocalDate.ofInstant(quando, calendario.fuso());
        if (dia.isBefore(PRIMEIRO_DIA) || dia.isAfter(ultimo)) {
            throw new CampoInvalidoException("bookedAt", chave);
        }
    }

    static void exigirCombinacao(Category categoria, Direction sentido, String campo) {
        boolean combina = switch (categoria.kind()) {
            case EXPENSE -> sentido == Direction.DEBIT;
            case INCOME -> sentido == Direction.CREDIT;
            case TRANSFER -> false;
        };
        if (!combina) {
            throw new CampoInvalidoException(campo, "validation.categoria-sentido");
        }
    }

    static void exigirPositivo(Money valor) {
        if (valor.amount().signum() <= 0) {
            throw new CampoInvalidoException("amount", "validation.valor-positivo");
        }
    }

    static CampoInvalidoException contaDesconhecida() {
        return new CampoInvalidoException("accountId", "validation.conta");
    }

    static CampoInvalidoException categoriaDesconhecida() {
        return new CampoInvalidoException("categoryId", "validation.categoria");
    }

    private RuntimeException recusaDe(UUID dono, UUID id) {
        return transacoes.find(dono, id).isPresent() ? new ConflitoException()
                : new RecursoNaoEncontradoException();
    }

    private static Money efeito(Transaction t) {
        return t.direction().effect(t.amount());
    }

    /** O aviso da transação nova: só ids. */
    static OutboxEvent criada(UUID dono, Transaction t) {
        return new OutboxEvent("Transaction", t.id(), "TransactionCreated",
                Map.of("userId", dono, "accountId", t.accountId(), "transactionId", t.id()));
    }

    /** O que a transação pôs no saldo: a pendente, nada. */
    static Money noSaldo(Transaction t) {
        return t.status() == Transaction.Status.POSTED ? efeito(t) : zero(t.amount());
    }

    private static Money zero(Money valor) {
        return new Money(BigDecimal.ZERO, valor.currency());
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
                ou(c.international(), atual.international()), atual.createdAt(), atual.version(), atual.tags(),
                atual.transferGroupId(), atual.installment(), atual.occurrence());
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
