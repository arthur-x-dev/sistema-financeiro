package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.users.application.port.in.UserProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * M-0049: as portas do {@code TransactionService} em memória, com o que o SQL promete: a versão no {@code WHERE} da
 * edição, a exclusão que devolve a linha uma vez só e o saldo que só muda em conta viva.
 */
final class LivroDeTeste implements TransactionStore {

    static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    /** Em ordem: a {@code MENOR} vem antes da {@code MAIOR}, que é a ordem de trava. */
    static final UUID MENOR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a1");
    static final UUID MAIOR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a2");
    static final UUID EM_DOLAR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a3");
    static final UUID EM_IENE = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a4");
    static final UUID EM_DINAR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a5");
    static final UUID GASTO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c1");
    static final UUID RECEITA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c2");
    static final UUID TRANSFERENCIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c3");
    /** M-0054: a «Transferência» do sistema, de id fixo na V11. */
    static final UUID DO_SISTEMA = UUID.fromString("01940000-0000-7000-8000-000000000017");
    /** M-0055: outra pessoa, para o job, que atravessa os donos. */
    static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000009");
    static final BigDecimal ABERTURA = new BigDecimal("100.00");

    final Map<UUID, Transaction> linhas = new LinkedHashMap<>();
    final Map<UUID, BigDecimal> saldos = new LinkedHashMap<>(
            Map.of(MENOR, ABERTURA, MAIOR, ABERTURA, EM_DOLAR, ABERTURA, EM_IENE, ABERTURA, EM_DINAR, ABERTURA));
    final Map<UUID, Category.Kind> categorias = Map.of(GASTO, Category.Kind.EXPENSE, RECEITA, Category.Kind.INCOME,
            TRANSFERENCIA, Category.Kind.TRANSFER, DO_SISTEMA, Category.Kind.TRANSFER);
    /** O que aconteceu, na ordem, com «fora:» quando não havia transação. */
    final List<String> passos = new ArrayList<>();
    final List<EventoDeAuditoria> auditados = new ArrayList<>();
    /** M-0066: o que foi para o outbox. */
    final List<OutboxEvent> eventos = new ArrayList<>();
    UUID contaSumida;
    /** M-0054: os ids, na ordem em que a exclusão os pediu. */
    final List<UUID> excluidas = new ArrayList<>();
    /** M-0052: o que o motor responde, e o que ele e o aprendizado receberam. */
    Categorizer.Match sugestao;
    final List<Categorizer.Text> consultados = new ArrayList<>();
    final List<Category.Kind> tiposPedidos = new ArrayList<>();
    final List<LearnCategory.Command> ensinados = new ArrayList<>();
    String fuso = "America/Sao_Paulo";
    /** M-0053: a grafia do primeiro uso de cada tag, pela forma sem caixa. */
    private final Map<String, String> tags = new LinkedHashMap<>();
    private boolean emTransacao;
    /** M-0055: o dono de cada linha que não é da Ana, o fuso de quem não usa {@code fuso} e quem não está ativo. */
    final Map<UUID, UUID> donos = new LinkedHashMap<>();
    final Map<UUID, String> fusos = new LinkedHashMap<>();
    final Set<UUID> inativos = new HashSet<>();
    /** M-0055: o saldo desta conta estoura, ou o que a {@code falhaDaConta} disser. */
    UUID contaEstourada;
    Runnable falhaDaConta = () -> {
        throw new ConflitoException();
    };
    /** M-0055: os pedidos de pendentes, com o limite de cada um. */
    final List<Integer> limites = new ArrayList<>();
    int transacoesAbertas;
    /** M-0055: o que outro pedido faz entre a lista das pendentes e a efetivação de uma. */
    Consumer<UUID> antesDeEfetivar = id -> { };

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            transacoesAbertas++;
            // como no banco: o que falha no meio não deixa resto
            Map<UUID, Transaction> antesDasLinhas = new LinkedHashMap<>(linhas);
            Map<UUID, BigDecimal> antesDosSaldos = new LinkedHashMap<>(saldos);
            int antesDaTrilha = auditados.size();
            int antesDosEventos = eventos.size();
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } catch (RuntimeException | Error e) {
                // como o TransactionTemplate, que desfaz também no Error
                linhas.clear();
                linhas.putAll(antesDasLinhas);
                saldos.putAll(antesDosSaldos);
                auditados.subList(antesDaTrilha, auditados.size()).clear();
                eventos.subList(antesDosEventos, eventos.size()).clear();
                throw e;
            } finally {
                emTransacao = false;
            }
        }
    };

    TransactionService servico(Clock relogio) {
        return new TransactionService(this, (dono, id) -> conta(dono, id), (dono, id, delta) -> mover(dono, id, delta),
                (dono, id) -> categoria(dono, id), (texto, tipo) -> {
                    passo("motor");
                    consultados.add(texto);
                    tiposPedidos.add(tipo);
                    return Optional.ofNullable(sugestao);
                }, comando -> {
                    passo("regra");
                    ensinados.add(comando);
                }, id -> inativos.contains(id) ? Optional.empty() : Optional.of(new UserProfile(id,
                        "test@exemplo.com", "Teste", List.of("USER"), "pt-BR", fusos.getOrDefault(id, fuso), 0)),
                evento -> {
                    passo("trilha");
                    auditados.add(evento);
                }, evento -> {
                    // M-0066: sem passo quando há transação, para a ordem das outras travas seguir como estava
                    if (!emTransacao) {
                        passo("outbox");
                    }
                    eventos.add(evento);
                    return UUID.randomUUID();
                }, relogio, transacao);
    }

    private void passo(String nome) {
        passos.add(emTransacao ? nome : "fora:" + nome);
    }

    private Optional<AccountView> conta(UUID dono, UUID id) {
        if (!(dono.equals(ANA) || dono.equals(BIA)) || !saldos.containsKey(id)) {
            return Optional.empty();
        }
        String moeda = id.equals(EM_DOLAR) ? "USD"
                : id.equals(EM_IENE) ? "JPY" : id.equals(EM_DINAR) ? "KWD" : "BRL";
        return Optional.of(new AccountView(id, AccountType.CASH, "Teste", null, null, new Money(ABERTURA,
                new com.fintrack.shared.money.CurrencyCode(moeda)), new Money(saldos.get(id),
                new com.fintrack.shared.money.CurrencyCode(moeda)), null, null, null, Instant.EPOCH, 0));
    }

    private boolean mover(UUID dono, UUID id, Money delta) {
        passo("saldo:" + id);
        if (id.equals(contaEstourada)) {
            falhaDaConta.run();
        }
        if (!(dono.equals(ANA) || dono.equals(BIA)) || id.equals(contaSumida) || !saldos.containsKey(id)) {
            return false;
        }
        saldos.merge(id, delta.amount(), BigDecimal::add);
        return true;
    }

    private Optional<Category> categoria(UUID dono, UUID id) {
        passo("categoria");
        return dono.equals(ANA) ? Optional.ofNullable(categorias.get(id))
                .map(tipo -> new Category(id, "Teste", tipo, null, true, 0)) : Optional.empty();
    }

    /** Abertura mais créditos menos débitos das linhas vivas e efetivadas da conta. */
    BigDecimal esperado(UUID conta) {
        BigDecimal soma = ABERTURA;
        for (Transaction t : linhas.values()) {
            if (t.accountId().equals(conta) && t.status() == Transaction.Status.POSTED) {
                BigDecimal valor = t.amount().amount();
                soma = t.direction() == Direction.CREDIT ? soma.add(valor) : soma.subtract(valor);
            }
        }
        return soma;
    }

    @Override
    public void insert(UUID userId, Transaction nova) {
        passo("linha");
        // como no banco: as tags só entram por replaceTags
        linhas.put(nova.id(), comTags(nova, nova.version(), nova.createdAt(), List.of()));
        if (!userId.equals(ANA)) {
            donos.put(nova.id(), userId);
        }
    }

    @Override
    public Optional<Transaction> find(UUID userId, UUID id) {
        return userId.equals(donos.getOrDefault(id, ANA)) ? Optional.ofNullable(linhas.get(id)) : Optional.empty();
    }

    @Override
    public Optional<Transaction> update(UUID userId, Transaction mudada, long versaoEsperada, Instant agora) {
        passo("linha");
        Transaction atual = find(userId, mudada.id()).orElse(null);
        if (atual == null || atual.version() != versaoEsperada) {
            return Optional.empty();
        }
        Transaction gravada = comTags(mudada, versaoEsperada + 1, atual.createdAt(), atual.tags());
        linhas.put(gravada.id(), gravada);
        return Optional.of(gravada);
    }

    @Override
    public List<String> replaceTags(UUID userId, UUID transactionId, List<String> novas) {
        passo("tags");
        Transaction atual = find(userId, transactionId).orElseThrow();
        List<String> gravadas = novas.stream().map(n -> tags.computeIfAbsent(n.toLowerCase(Locale.ROOT), c -> n))
                .distinct().sorted(Comparator.comparing(n -> n.toLowerCase(Locale.ROOT))).toList();
        linhas.put(transactionId, comTags(atual, atual.version(), atual.createdAt(), gravadas));
        return gravadas;
    }

    private static Transaction comTags(Transaction t, long versao, Instant criada, List<String> nomes) {
        return new Transaction(t.id(), t.accountId(), t.amount(), t.direction(), t.status(), t.bookedAt(),
                t.description(), t.merchantName(), t.categoryId(), t.categorySource(), t.origin(), t.notes(),
                t.international(), criada, versao, nomes, t.transferGroupId(), t.installment(), t.occurrence());
    }

    @Override
    public Optional<Transaction> softDelete(UUID userId, UUID id, Instant agora) {
        passo("linha");
        excluidas.add(id);
        return find(userId, id).map(t -> linhas.remove(t.id()));
    }

    @Override
    public List<Transaction> findTransfer(UUID userId, UUID transferGroupId) {
        // na ordem inversa dos ids: quem exclui ordena por conta própria
        return linhas.values().stream()
                .filter(t -> userId.equals(ANA) && transferGroupId.equals(t.transferGroupId()))
                .sorted(Comparator.comparing((Transaction t) -> t.id().toString()).reversed()).toList();
    }

    @Override
    public List<Pending> findPending(Instant before, Pending after, int limit) {
        limites.add(limit);
        Comparator<Pending> ordem = Comparator.comparing(Pending::bookedAt).thenComparing(p -> p.id().toString());
        return linhas.values().stream()
                .filter(t -> t.status() == Transaction.Status.PENDING && t.bookedAt().isBefore(before))
                .map(t -> new Pending(t.id(), donos.getOrDefault(t.id(), ANA), t.bookedAt()))
                .filter(p -> after == null || ordem.compare(p, after) > 0)
                .sorted(ordem).limit(limit).toList();
    }

    @Override
    public Optional<Transaction> post(UUID userId, UUID id, Instant before, Instant agora) {
        antesDeEfetivar.accept(id);
        passo("linha");
        Transaction t = find(userId, id).orElse(null);
        if (t == null || t.status() != Transaction.Status.PENDING || !t.bookedAt().isBefore(before)) {
            return Optional.empty();
        }
        Transaction efetivada = new Transaction(t.id(), t.accountId(), t.amount(), t.direction(),
                Transaction.Status.POSTED, t.bookedAt(), t.description(), t.merchantName(), t.categoryId(),
                t.categorySource(), t.origin(), t.notes(), t.international(), t.createdAt(), t.version() + 1,
                t.tags(), t.transferGroupId(), t.installment(), t.occurrence());
        linhas.put(id, efetivada);
        return Optional.of(efetivada);
    }

    @Override
    public boolean existsInAccount(UUID userId, UUID accountId) {
        return linhas.values().stream().anyMatch(t -> t.accountId().equals(accountId));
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
