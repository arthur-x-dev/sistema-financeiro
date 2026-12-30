package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.users.application.port.in.UserProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
    static final UUID GASTO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c1");
    static final UUID RECEITA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c2");
    static final UUID TRANSFERENCIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c3");
    /** M-0054: a «Transferência» do sistema, de id fixo na V11. */
    static final UUID DO_SISTEMA = UUID.fromString("01940000-0000-7000-8000-000000000017");
    static final BigDecimal ABERTURA = new BigDecimal("100.00");

    final Map<UUID, Transaction> linhas = new LinkedHashMap<>();
    final Map<UUID, BigDecimal> saldos = new LinkedHashMap<>(
            Map.of(MENOR, ABERTURA, MAIOR, ABERTURA, EM_DOLAR, ABERTURA));
    final Map<UUID, Category.Kind> categorias = Map.of(GASTO, Category.Kind.EXPENSE, RECEITA, Category.Kind.INCOME,
            TRANSFERENCIA, Category.Kind.TRANSFER, DO_SISTEMA, Category.Kind.TRANSFER);
    /** O que aconteceu, na ordem, com «fora:» quando não havia transação. */
    final List<String> passos = new ArrayList<>();
    final List<EventoDeAuditoria> auditados = new ArrayList<>();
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

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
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
                }, id -> Optional.of(new UserProfile(id, "test@exemplo.com", "Teste",
                        List.of("USER"), "pt-BR", fuso, 0)),
                evento -> {
                    passo("trilha");
                    auditados.add(evento);
                }, relogio, transacao);
    }

    private void passo(String nome) {
        passos.add(emTransacao ? nome : "fora:" + nome);
    }

    private Optional<AccountView> conta(UUID dono, UUID id) {
        if (!dono.equals(ANA) || !saldos.containsKey(id)) {
            return Optional.empty();
        }
        String moeda = id.equals(EM_DOLAR) ? "USD" : "BRL";
        return Optional.of(new AccountView(id, AccountType.CASH, "Teste", null, null, new Money(ABERTURA,
                new com.fintrack.shared.money.CurrencyCode(moeda)), new Money(saldos.get(id),
                new com.fintrack.shared.money.CurrencyCode(moeda)), null, null, null, Instant.EPOCH, 0));
    }

    private boolean mover(UUID dono, UUID id, Money delta) {
        passo("saldo:" + id);
        if (!dono.equals(ANA) || id.equals(contaSumida) || !saldos.containsKey(id)) {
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

    /** Abertura mais créditos menos débitos das linhas vivas da conta. */
    BigDecimal esperado(UUID conta) {
        BigDecimal soma = ABERTURA;
        for (Transaction t : linhas.values()) {
            if (t.accountId().equals(conta)) {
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
    }

    @Override
    public Optional<Transaction> find(UUID userId, UUID id) {
        return userId.equals(ANA) ? Optional.ofNullable(linhas.get(id)) : Optional.empty();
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
                t.international(), criada, versao, nomes, t.transferGroupId());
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
