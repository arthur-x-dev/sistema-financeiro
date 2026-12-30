package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.RecurrenceStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import com.fintrack.transactions.domain.Schedule;
import com.fintrack.users.application.port.in.UserProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * M-0056: as portas do {@code RecurrenceService} em memória, com o que o SQL promete (a versão no {@code WHERE}) e com a
 * transação de banco que desfaz a próxima data junto com o lançamento.
 */
final class LivroDeRecorrencias implements RecurrenceStore {

    static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000009");
    static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a1");
    static final UUID OUTRA_CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a2");
    static final UUID EM_DOLAR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a3");
    static final UUID GASTO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c1");
    static final UUID RECEITA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c2");

    final Map<UUID, Recurrence> linhas = new LinkedHashMap<>();
    final Map<UUID, UUID> donos = new LinkedHashMap<>();
    final List<CreateTransaction.Command> lancados = new ArrayList<>();
    final List<EventoDeAuditoria> auditados = new ArrayList<>();
    /** O que aconteceu, na ordem, com «fora:» quando não havia transação. */
    final List<String> passos = new ArrayList<>();
    final Map<UUID, String> fusos = new LinkedHashMap<>();
    final Set<UUID> inativos = new HashSet<>();
    final List<Integer> limites = new ArrayList<>();
    UUID contaSumida;
    /** O que o lançamento faz antes de gravar: é por aqui que um item falha. */
    Consumer<CreateTransaction.Command> aoLancar = comando -> { };
    /** O que outro pedido faz entre a leitura da linha e o avanço dela. */
    Runnable antesDeAvancar = () -> { };
    private int profundidade;

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            Map<UUID, Recurrence> antes = new LinkedHashMap<>(linhas);
            int lancamentos = lancados.size();
            int trilha = auditados.size();
            profundidade++;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } catch (RuntimeException | Error e) {
                linhas.clear();
                linhas.putAll(antes);
                lancados.subList(lancamentos, lancados.size()).clear();
                auditados.subList(trilha, auditados.size()).clear();
                throw e;
            } finally {
                profundidade--;
            }
        }
    };

    RecurrenceService servico(Clock relogio) {
        return new RecurrenceService(this, (dono, id) -> conta(id), (dono, id, delta) -> {
            passo("conta:" + id + ":" + delta.amount().signum());
            return !id.equals(contaSumida) && conta(id).isPresent();
        }, (dono, id) -> {
            passo("categoria");
            return dono.equals(ANA) && (id.equals(GASTO) || id.equals(RECEITA))
                    ? Optional.of(new Category(id, "Teste",
                            id.equals(GASTO) ? Category.Kind.EXPENSE : Category.Kind.INCOME, null, false, 0))
                    : Optional.empty();
        }, id -> inativos.contains(id) ? Optional.empty() : Optional.of(new UserProfile(id, "test@exemplo.com",
                "Teste", List.of("USER"), "pt-BR", fusos.getOrDefault(id, "America/Sao_Paulo"), 0)),
                comando -> {
                    passo("lancamento");
                    aoLancar.accept(comando);
                    lancados.add(comando);
                    return lancamento(comando);
                }, evento -> {
                    passo("trilha");
                    auditados.add(evento);
                }, relogio, transacao);
    }

    private static Transaction lancamento(CreateTransaction.Command c) {
        return new Transaction(UUID.randomUUID(), c.accountId(), c.amount(), c.direction(), Transaction.Status.POSTED,
                c.bookedAt(), c.description(), c.merchantName(), c.categoryId(), Transaction.CategorySource.NONE,
                Transaction.Origin.MANUAL, null, false, Instant.EPOCH, 0, List.of(), null, null, c.occurrence());
    }

    private void passo(String nome) {
        passos.add(profundidade > 0 ? nome : "fora:" + nome);
    }

    private static Optional<AccountView> conta(UUID id) {
        if (!(id.equals(CONTA) || id.equals(OUTRA_CONTA) || id.equals(EM_DOLAR))) {
            return Optional.empty();
        }
        CurrencyCode moeda = new CurrencyCode(id.equals(EM_DOLAR) ? "USD" : "BRL");
        Money zero = new Money(BigDecimal.ZERO, moeda);
        return Optional.of(new AccountView(id, AccountType.CASH, "Teste", null, null, zero, zero, null, null, null,
                Instant.EPOCH, 0));
    }

    /** Uma recorrência gravada direto, com a primeira data dada como próxima. */
    Recurrence semear(UUID dono, Frequency frequencia, String proxima, String fim, UUID categoria) {
        Recurrence r = new Recurrence(UUID.randomUUID(), CONTA, Money.of("30.00", "BRL"), Direction.DEBIT,
                "test-descricao-reservada", "test-loja", categoria,
                Schedule.of(frequencia, LocalDate.parse(proxima)), LocalDate.parse(proxima),
                fim == null ? null : LocalDate.parse(fim), Instant.EPOCH, 0);
        linhas.put(r.id(), r);
        donos.put(r.id(), dono);
        return r;
    }

    static Recurrence com(Recurrence r, LocalDate proxima, UUID categoria, long versao) {
        return new Recurrence(r.id(), r.accountId(), r.amount(), r.direction(), r.description(), r.merchantName(),
                categoria, r.schedule(), proxima, r.endDate(), r.createdAt(), versao);
    }

    @Override
    public void insert(UUID userId, Recurrence nova) {
        passo("linha");
        linhas.put(nova.id(), nova);
        donos.put(nova.id(), userId);
    }

    @Override
    public Optional<Recurrence> find(UUID userId, UUID id) {
        return userId.equals(donos.get(id)) ? Optional.ofNullable(linhas.get(id)) : Optional.empty();
    }

    @Override
    public Pagina<Recurrence> list(UUID userId, PedidoDePagina page) {
        List<Recurrence> da = linhas.values().stream().filter(r -> userId.equals(donos.get(r.id()))).toList();
        return Pagina.de(da, page, da.size());
    }

    @Override
    public Optional<Recurrence> update(UUID userId, Recurrence mudada, long versaoEsperada, Instant agora) {
        passo("linha");
        Recurrence atual = find(userId, mudada.id()).orElse(null);
        if (atual == null || atual.version() != versaoEsperada) {
            return Optional.empty();
        }
        Recurrence gravada = com(mudada, mudada.nextDate(), mudada.categoryId(), versaoEsperada + 1);
        linhas.put(gravada.id(), gravada);
        return Optional.of(gravada);
    }

    @Override
    public boolean softDelete(UUID userId, UUID id, Instant agora) {
        passo("linha");
        return find(userId, id).map(r -> linhas.remove(id)).isPresent();
    }

    @Override
    public List<Due> findDue(LocalDate until, UUID after, int limit) {
        limites.add(limit);
        return linhas.values().stream()
                .filter(r -> !r.nextDate().isAfter(until))
                .filter(r -> r.endDate() == null || !r.nextDate().isAfter(r.endDate()))
                .sorted(Comparator.comparing((Recurrence r) -> r.id().toString()))
                .filter(r -> after == null || r.id().toString().compareTo(after.toString()) > 0)
                .limit(limit)
                .map(r -> new Due(r.id(), donos.get(r.id())))
                .toList();
    }

    @Override
    public boolean advance(UUID userId, UUID id, long expectedVersion, LocalDate next, Instant agora) {
        antesDeAvancar.run();
        passo("linha");
        Recurrence atual = find(userId, id).orElse(null);
        if (atual == null || atual.version() != expectedVersion) {
            return false;
        }
        linhas.put(id, com(atual, next, atual.categoryId(), expectedVersion + 1));
        return true;
    }

    @Override
    public boolean existsInAccount(UUID userId, UUID accountId) {
        throw new UnsupportedOperationException("do ouvinte, fora do serviço");
    }

    @Override
    public void uncategorize(UUID userId, UUID categoryId, Instant agora) {
        throw new UnsupportedOperationException("do ouvinte, fora do serviço");
    }

    @Override
    public void purge(UUID userId) {
        throw new UnsupportedOperationException("do ouvinte, fora do serviço");
    }
}
