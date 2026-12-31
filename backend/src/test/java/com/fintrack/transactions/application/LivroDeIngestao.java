package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.IngestionStore;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.users.application.port.in.UserProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
 * M-0066: as portas do {@code IngestionService} em memória, com o que o SQL promete: a chave única (por conexão, ou por
 * conta sem conexão, também com as excluídas), a versão no {@code WHERE} da escrita e o desfazer na falha.
 */
final class LivroDeIngestao implements IngestionStore {

    static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    static final UUID CONEXAO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000d1");
    static final UUID CONEXAO_ANTIGA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000d0");
    /** Contas da conexão, na ordem de trava: {@code MENOR} antes de {@code MAIOR}. */
    static final UUID MENOR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a1");
    static final UUID MAIOR = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a2");
    static final UUID MANUAL = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a3");
    static final UUID DE_OUTRA_CONEXAO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a4");
    static final UUID DESCONHECIDA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000a9");
    static final UUID GASTO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c1");
    static final UUID RECEITA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0000000000c2");
    static final UUID DE_TRANSFERENCIA = UUID.fromString("01940000-0000-7000-8000-000000000017");

    final Map<UUID, Stored> linhas = new LinkedHashMap<>();
    /** A suspeita de cada linha: quem, e de qual. */
    final Map<UUID, UUID> suspeitas = new LinkedHashMap<>();
    final Map<UUID, BigDecimal> saldos = new LinkedHashMap<>(Map.of(MENOR, BigDecimal.ZERO, MAIOR, BigDecimal.ZERO,
            MANUAL, BigDecimal.ZERO, DE_OUTRA_CONEXAO, BigDecimal.ZERO));
    final Map<UUID, UUID> conexaoDaConta = new LinkedHashMap<>(
            Map.of(MENOR, CONEXAO, MAIOR, CONEXAO, DE_OUTRA_CONEXAO, CONEXAO_ANTIGA));
    /** O que aconteceu, na ordem, com «fora:» quando não havia transação. */
    final List<String> passos = new ArrayList<>();
    final List<EventoDeAuditoria> auditados = new ArrayList<>();
    final List<OutboxEvent> eventos = new ArrayList<>();
    final List<Categorizer.Text> consultados = new ArrayList<>();
    /** Com {@code true}, o motor responde a categoria do tipo pedido. */
    boolean temRegra = true;
    UUID contaSumida;
    boolean semPerfil;
    String fuso = "America/Sao_Paulo";
    /** O que outro pedido grava entre a trava e a primeira inserção. */
    Consumer<Stored> antesDeInserir = nova -> { };
    /** O que outro pedido grava entre a trava e a leitura das parecidas. */
    Runnable antesDeLerParecidas = () -> { };
    /** O que outro pedido grava antes da primeira tentativa de mudar uma linha, já tudo lido. */
    Runnable antesDeMudar = () -> { };
    private boolean emTransacao;

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            Map<UUID, Stored> antesDasLinhas = new LinkedHashMap<>(linhas);
            Map<UUID, BigDecimal> antesDosSaldos = new LinkedHashMap<>(saldos);
            int antesDaTrilha = auditados.size();
            int antesDosEventos = eventos.size();
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } catch (RuntimeException | Error e) {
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

    IngestionService servico(Clock relogio) {
        return new IngestionService(this, (dono, id) -> conta(dono, id), (dono, id, delta) -> mover(dono, id, delta),
                (texto, tipo) -> {
                    passo("motor");
                    consultados.add(texto);
                    UUID categoria = tipo == Category.Kind.EXPENSE ? GASTO : RECEITA;
                    return temRegra ? Optional.of(new Categorizer.Match(categoria, GASTO, CategoryRule.Source.USER))
                            : Optional.empty();
                }, id -> semPerfil ? Optional.empty() : Optional.of(new UserProfile(id, "test@exemplo.com", "Teste",
                        List.of("USER"), "pt-BR", fuso, 0)),
                evento -> {
                    passo("trilha");
                    auditados.add(evento);
                }, evento -> {
                    passo("outbox");
                    eventos.add(evento);
                    return UUID.randomUUID();
                }, relogio, transacao);
    }

    private void passo(String nome) {
        passos.add(emTransacao ? nome : "fora:" + nome);
    }

    private Optional<AccountView> conta(UUID dono, UUID id) {
        if (!dono.equals(ANA) || !saldos.containsKey(id)) {
            return Optional.empty();
        }
        Money saldo = new Money(saldos.get(id), new CurrencyCode("BRL"));
        return Optional.of(new AccountView(id, AccountType.CHECKING, "Teste", null, null, saldo, saldo, null, null,
                null, Instant.EPOCH, 0, conexaoDaConta.get(id)));
    }

    private boolean mover(UUID dono, UUID id, Money delta) {
        passo("saldo:" + id);
        if (!dono.equals(ANA) || id.equals(contaSumida) || !saldos.containsKey(id)) {
            return false;
        }
        saldos.merge(id, delta.amount(), BigDecimal::add);
        return true;
    }

    /** Créditos menos débitos das linhas vivas e efetivadas da conta; todas as contas abrem em zero. */
    BigDecimal esperado(UUID conta) {
        BigDecimal soma = BigDecimal.ZERO;
        for (Stored s : linhas.values()) {
            Transaction t = s.transaction();
            if (!s.deleted() && t.accountId().equals(conta) && t.status() == Transaction.Status.POSTED) {
                BigDecimal valor = t.amount().amount();
                soma = t.direction() == Direction.CREDIT ? soma.add(valor) : soma.subtract(valor);
            }
        }
        return soma;
    }

    /** Uma linha que já estava no banco; só a efetivada e viva entra no saldo. */
    Transaction semear(Transaction t, UUID conexao, String idExterno, boolean excluida) {
        linhas.put(t.id(), new Stored(t, conexao, idExterno, excluida, false));
        if (!excluida && t.status() == Transaction.Status.POSTED) {
            saldos.merge(t.accountId(), t.direction().effect(t.amount()).amount(), BigDecimal::add);
        }
        return t;
    }

    Stored unica(String idExterno) {
        List<Stored> achadas = linhas.values().stream().filter(s -> idExterno.equals(s.externalId())).toList();
        if (achadas.size() != 1) {
            throw new AssertionError("esperava uma linha com " + idExterno + ", há " + achadas.size());
        }
        return achadas.get(0);
    }

    private boolean mesmaChave(Stored s, UUID conexao, UUID conta, String idExterno) {
        if (!idExterno.equals(s.externalId())) {
            return false;
        }
        return conexao != null ? conexao.equals(s.connectionId())
                : s.connectionId() == null && s.transaction().accountId().equals(conta);
    }

    @Override
    public List<Stored> lock(UUID userId, UUID connectionId, List<Key> keys) {
        passo("trava");
        return linhas.values().stream()
                .filter(s -> userId.equals(ANA)
                        && keys.stream().anyMatch(k -> mesmaChave(s, connectionId, k.accountId(), k.externalId())))
                .sorted(Comparator.comparing((Stored s) -> s.transaction().id().toString())).toList();
    }

    @Override
    public boolean insert(UUID userId, Stored nova, UUID duplicateOfId) {
        antesDeInserir.accept(nova);
        passo("linha:" + nova.externalId());
        if (linhas.values().stream().anyMatch(
                s -> mesmaChave(s, nova.connectionId(), nova.transaction().accountId(), nova.externalId()))) {
            return false;
        }
        linhas.put(nova.transaction().id(), nova);
        if (duplicateOfId != null) {
            suspeitas.put(nova.transaction().id(), duplicateOfId);
        }
        return true;
    }

    @Override
    public List<Candidate> candidates(UUID userId, UUID accountId, Instant from, Instant until, Money amount,
            Direction direction) {
        antesDeLerParecidas.run();
        antesDeLerParecidas = () -> { };
        List<Candidate> lidas = linhas.values().stream()
                .filter(s -> {
                    Transaction t = s.transaction();
                    return userId.equals(ANA) && t.accountId().equals(accountId) && !t.bookedAt().isBefore(from)
                            && t.bookedAt().isBefore(until) && t.amount().equals(amount)
                            && t.direction() == direction;
                })
                .map(s -> new Candidate(s, suspeitas.containsKey(s.transaction().id())
                        || suspeitas.entrySet().stream().anyMatch(e -> e.getValue().equals(s.transaction().id())
                                && !linhas.get(e.getKey()).deleted())))
                .toList();
        return lidas;
    }

    @Override
    public boolean update(UUID userId, Stored mudada, long versaoEsperada, Instant agora) {
        antesDeMudar.run();
        antesDeMudar = () -> { };
        passo("linha:" + mudada.externalId());
        Stored atual = linhas.get(mudada.transaction().id());
        if (atual == null || atual.transaction().version() != versaoEsperada) {
            return false;
        }
        Transaction t = mudada.transaction();
        Transaction gravada = new Transaction(t.id(), t.accountId(), t.amount(), t.direction(), t.status(),
                t.bookedAt(), t.description(), t.merchantName(), t.categoryId(), t.categorySource(), t.origin(),
                t.notes(), t.international(), t.createdAt(), versaoEsperada + 1, t.tags(), t.transferGroupId(),
                t.installment(), t.occurrence());
        linhas.put(t.id(), new Stored(gravada, mudada.connectionId(), mudada.externalId(), mudada.deleted(),
                mudada.withdrawn()));
        return true;
    }

    @Override
    public List<UUID> withdraw(UUID userId, UUID connectionId, Instant since, Set<String> seen, Instant agora) {
        passo("retirada");
        List<UUID> saem = linhas.values().stream()
                .filter(s -> userId.equals(ANA) && !s.deleted() && connectionId.equals(s.connectionId())
                        && s.transaction().status() == Transaction.Status.PENDING
                        && !s.transaction().bookedAt().isBefore(since) && !seen.contains(s.externalId()))
                .map(s -> s.transaction().id()).toList();
        saem.forEach(id -> {
            Stored s = linhas.get(id);
            linhas.put(id, new Stored(s.transaction(), s.connectionId(), s.externalId(), true, true));
        });
        return saem;
    }
}
