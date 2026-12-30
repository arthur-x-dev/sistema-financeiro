package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.LockCategory;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CreateRecurrence;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteRecurrence;
import com.fintrack.transactions.application.port.in.GenerateDueTransactions;
import com.fintrack.transactions.application.port.in.ListRecurrences;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateRecurrence;
import com.fintrack.transactions.application.port.out.RecurrenceStore;
import com.fintrack.transactions.domain.Schedule;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UserProfile;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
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
 * As recorrências da pessoa e a criação das transações delas. A ordem de trava é a das transações, com a recorrência entre
 * a categoria e a transação: categoria, recorrência, transação, conta. A trilha guarda a ação, o id e nomes de campos,
 * nunca valores nem textos.
 *
 * <p>Quem passa a apontar para uma conta move zero nela, que assim é travada e conferida: sem isso a exclusão dela passaria
 * ao lado.
 */
public final class RecurrenceService
        implements CreateRecurrence, ListRecurrences, UpdateRecurrence, DeleteRecurrence, GenerateDueTransactions {

    private static final Logger LOG = LoggerFactory.getLogger(RecurrenceService.class);
    private static final String ENTIDADE = "recurrence";
    private static final int ANOS_ADIANTE = 5;
    private static final int LOTE = 100;
    /** Por recorrência e rodada; o que sobrar sai na seguinte. */
    private static final int TETO = 60;
    /** Nenhum fuso está num dia depois do de UTC daqui a isto. */
    private static final Duration FOLGA_DE_FUSO = Duration.ofDays(2);

    private final RecurrenceStore recorrencias;
    private final FindAccount contas;
    private final MoveBalance saldos;
    private final LockCategory categorias;
    private final FindProfile perfis;
    private final CreateTransaction lancamento;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public RecurrenceService(RecurrenceStore recorrencias, FindAccount contas, MoveBalance saldos,
            LockCategory categorias, FindProfile perfis, CreateTransaction lancamento, TrilhaDeAuditoria trilha,
            Clock clock, TransactionOperations transacao) {
        this.recorrencias = Objects.requireNonNull(recorrencias);
        this.contas = Objects.requireNonNull(contas);
        this.saldos = Objects.requireNonNull(saldos);
        this.categorias = Objects.requireNonNull(categorias);
        this.perfis = Objects.requireNonNull(perfis);
        this.lancamento = Objects.requireNonNull(lancamento);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public Recurrence create(CreateRecurrence.Command comando) {
        TransactionService.exigirPositivo(comando.amount());
        return transacao.execute(status -> criar(comando));
    }

    @Override
    public Pagina<Recurrence> list(UUID userId, PedidoDePagina page) {
        return recorrencias.list(userId, page);
    }

    @Override
    public Recurrence update(UpdateRecurrence.Command comando) {
        return transacao.execute(status -> editar(comando));
    }

    @Override
    public void delete(UUID userId, UUID id, String ip) {
        transacao.executeWithoutResult(status -> {
            if (!recorrencias.softDelete(userId, id, agora())) {
                throw new RecursoNaoEncontradoException();
            }
            registrar(userId, "RECURRENCE_DELETED", id, ip, null);
        });
    }

    @Override
    public int generateDue() {
        Instant agora = agora();
        LocalDate corte = LocalDate.ofInstant(agora.plus(FOLGA_DE_FUSO), ZoneOffset.UTC);
        int criadas = 0;
        UUID ultima = null;
        List<RecurrenceStore.Due> lote;
        do {
            // a posição é o id: a próxima data anda durante a rodada
            lote = recorrencias.findDue(corte, ultima, LOTE);
            for (RecurrenceStore.Due devida : lote) {
                int dela = 0;
                while (dela < TETO && gerarSozinha(devida, agora)) {
                    dela++;
                }
                criadas += dela;
                ultima = devida.id();
            }
        } while (lote.size() == LOTE);
        return criadas;
    }

    /** Uma transação de banco por ocorrência: a falha desfaz só ela, e nem um {@code Error} para a rodada. */
    private boolean gerarSozinha(RecurrenceStore.Due devida, Instant agora) {
        try {
            return Boolean.TRUE.equals(transacao.execute(status -> gerar(devida, agora)));
        } catch (RuntimeException | Error e) {
            // só o tipo: a mensagem do banco pode trazer o valor ou o texto da pessoa
            LOG.warn("Falha ao lancar a recorrencia {} ({}); fica para a proxima rodada", devida.id(),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    /** Falso quando não há o que criar agora para esta recorrência. */
    private boolean gerar(RecurrenceStore.Due devida, Instant agora) {
        UUID dono = devida.userId();
        Optional<UserProfile> perfil = perfis.find(dono);
        if (perfil.isEmpty()) {
            return false;
        }
        Optional<Recurrence> lida = recorrencias.find(dono, devida.id());
        if (lida.isEmpty()) {
            return false;
        }
        Recurrence r = lida.get();
        ZoneId fuso = ZoneId.of(perfil.get().timezone());
        LocalDate dia = r.nextDate();
        if (r.ended() || dia.isAfter(LocalDate.ofInstant(agora, fuso))) {
            return false;
        }
        // excluída depois da leitura: a linha já foi ou vai ser solta, e a rodada seguinte a lança sem categoria
        if (r.categoryId() != null && categorias.lock(dono, r.categoryId()).isEmpty()) {
            return false;
        }
        // antes do lançamento: quem perde a disputa pela linha não cria nada
        if (!recorrencias.advance(dono, r.id(), r.version(), r.schedule().after(dia), agora)) {
            return false;
        }
        lancamento.create(new CreateTransaction.Command(dono, r.accountId(), r.amount(), r.direction(),
                dia.atTime(LocalTime.NOON).atZone(fuso).toInstant(), r.description(), r.merchantName(),
                r.categoryId(), null, false, List.of(), null, new Transaction.Occurrence(r.id(), dia), null));
        return true;
    }

    private Recurrence criar(CreateRecurrence.Command comando) {
        UUID dono = comando.userId();
        AccountView conta = contaDe(dono, comando.accountId());
        if (!conta.openingBalance().currency().equals(comando.amount().currency())) {
            throw new CampoInvalidoException("amount", "validation.moeda-da-conta");
        }
        LocalDate hoje = hoje(dono);
        if (comando.startDate().isBefore(hoje) || comando.startDate().isAfter(hoje.plusYears(ANOS_ADIANTE))) {
            throw new CampoInvalidoException("startDate", "validation.data-inicial");
        }
        if (comando.endDate() != null && comando.endDate().isBefore(comando.startDate())) {
            throw new CampoInvalidoException("endDate", "validation.data-final");
        }
        if (comando.categoryId() != null) {
            Category categoria = categorias.lock(dono, comando.categoryId())
                    .orElseThrow(TransactionService::categoriaDesconhecida);
            TransactionService.exigirCombinacao(categoria, comando.direction(), "categoryId");
        }
        Instant agora = agora();
        Recurrence nova = new Recurrence(UuidCreator.getTimeOrderedEpoch(agora), comando.accountId(),
                comando.amount(), comando.direction(), comando.description(), comando.merchantName(),
                comando.categoryId(), Schedule.of(comando.frequency(), comando.startDate()), comando.startDate(),
                comando.endDate(), agora, 0);
        recorrencias.insert(dono, nova);
        travarConta(dono, nova);
        registrar(dono, "RECURRENCE_CREATED", nova.id(), comando.ip(), null);
        return nova;
    }

    private Recurrence editar(UpdateRecurrence.Command comando) {
        UUID dono = comando.userId();
        Recurrence atual = recorrencias.find(dono, comando.id()).orElseThrow(RecursoNaoEncontradoException::new);
        if (atual.version() != comando.expectedVersion()) {
            throw new ConflitoException();
        }
        if (comando.amount() != null) {
            TransactionService.exigirPositivo(comando.amount());
        }
        Recurrence mudada = aplicar(atual, comando);
        exigirContaEMoeda(dono, atual, mudada, comando.amount() != null);
        if (comando.endDate() != null && comando.endDate().isBefore(hoje(dono))) {
            throw new CampoInvalidoException("endDate", "validation.data-final-passada");
        }
        if (mudada.categoryId() != null && (comando.categoryId() != null || comando.direction() != null)) {
            travarCategoria(dono, mudada, comando.categoryId() != null);
        }
        if (atual.ended() && !mudada.ended()) {
            mudada = retomada(mudada, hoje(dono));
        }
        Recurrence gravada = recorrencias.update(dono, mudada, comando.expectedVersion(), agora())
                .orElseThrow(() -> recusaDe(dono, comando.id()));
        if (!gravada.accountId().equals(atual.accountId())) {
            travarConta(dono, gravada);
        }
        registrar(dono, "RECURRENCE_UPDATED", comando.id(), comando.ip(), Map.of("fields", camposDe(comando)));
        return gravada;
    }

    private static Recurrence aplicar(Recurrence atual, UpdateRecurrence.Command c) {
        Schedule agenda = c.frequency() == null || c.frequency() == atual.schedule().frequency() ? atual.schedule()
                : Schedule.of(c.frequency(), atual.nextDate());
        return new Recurrence(atual.id(), ou(c.accountId(), atual.accountId()), ou(c.amount(), atual.amount()),
                ou(c.direction(), atual.direction()), ou(c.description(), atual.description()),
                c.cleared().contains("merchantName") ? null : ou(c.merchantName(), atual.merchantName()),
                c.cleared().contains("categoryId") ? null : ou(c.categoryId(), atual.categoryId()), agenda,
                atual.nextDate(), c.cleared().contains("endDate") ? null : ou(c.endDate(), atual.endDate()),
                atual.createdAt(), atual.version());
    }

    /** A encerrada que volta a valer não cria o que ficou entre o fim antigo e hoje. */
    private static Recurrence retomada(Recurrence r, LocalDate hoje) {
        LocalDate proxima = r.nextDate();
        while (proxima.isBefore(hoje)) {
            proxima = r.schedule().after(proxima);
        }
        return new Recurrence(r.id(), r.accountId(), r.amount(), r.direction(), r.description(), r.merchantName(),
                r.categoryId(), r.schedule(), proxima, r.endDate(), r.createdAt(), r.version());
    }

    private void exigirContaEMoeda(UUID dono, Recurrence atual, Recurrence mudada, boolean veioValor) {
        boolean trocou = !mudada.accountId().equals(atual.accountId());
        // a moeda de uma conta não muda: sem troca, a do valor atual é a dela
        boolean outraMoeda = trocou
                ? !contaDe(dono, mudada.accountId()).openingBalance().currency().equals(mudada.amount().currency())
                : !atual.amount().currency().equals(mudada.amount().currency());
        if (outraMoeda) {
            throw new CampoInvalidoException(veioValor ? "amount" : "accountId", "validation.moeda-da-conta");
        }
    }

    private void travarCategoria(UUID dono, Recurrence mudada, boolean veioCategoria) {
        Optional<Category> categoria = categorias.lock(dono, mudada.categoryId());
        if (categoria.isEmpty()) {
            // a que a recorrência já tinha só some se foi excluída depois da leitura, e a versão mudou junto
            throw veioCategoria ? TransactionService.categoriaDesconhecida() : new ConflitoException();
        }
        TransactionService.exigirCombinacao(categoria.get(), mudada.direction(),
                veioCategoria ? "categoryId" : "direction");
    }

    /** Move zero: trava a conta e confere que ela vive. A recusa desfaz o que a transação de banco já fez. */
    private void travarConta(UUID dono, Recurrence r) {
        if (!saldos.move(dono, r.accountId(), new Money(BigDecimal.ZERO, r.amount().currency()))) {
            throw TransactionService.contaDesconhecida();
        }
    }

    private AccountView contaDe(UUID dono, UUID conta) {
        return contas.find(dono, conta).orElseThrow(TransactionService::contaDesconhecida);
    }

    private LocalDate hoje(UUID dono) {
        ZoneId fuso = ZoneId.of(perfis.find(dono).map(UserProfile::timezone)
                .orElseThrow(NaoAutenticadoException::new));
        return LocalDate.ofInstant(clock.instant(), fuso);
    }

    private RuntimeException recusaDe(UUID dono, UUID id) {
        return recorrencias.find(dono, id).isPresent() ? new ConflitoException()
                : new RecursoNaoEncontradoException();
    }

    // o banco guarda microssegundos: sem truncar, o 201 mostraria uma hora que a leitura seguinte não repete
    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static <T> T ou(T novo, T atual) {
        return novo == null ? atual : novo;
    }

    private void registrar(UUID ator, String acao, UUID id, String ip, Map<String, Object> detalhes) {
        trilha.registrar(new EventoDeAuditoria(ator, acao, ENTIDADE, id, ip, detalhes));
    }

    private static List<String> camposDe(UpdateRecurrence.Command c) {
        List<String> campos = new ArrayList<>();
        anotar(campos, "accountId", c.accountId());
        anotar(campos, "amount", c.amount());
        anotar(campos, "direction", c.direction());
        anotar(campos, "description", c.description());
        anotar(campos, "merchantName", c.merchantName());
        anotar(campos, "categoryId", c.categoryId());
        anotar(campos, "frequency", c.frequency());
        anotar(campos, "endDate", c.endDate());
        c.cleared().stream().sorted().forEach(campos::add);
        return campos;
    }

    private static void anotar(List<String> campos, String nome, Object valor) {
        if (valor != null) {
            campos.add(nome);
        }
    }
}
