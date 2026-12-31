package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.text.TextNormalizer;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.IngestionStore;
import com.fintrack.transactions.application.port.out.IngestionStore.Candidate;
import com.fintrack.transactions.application.port.out.IngestionStore.Key;
import com.fintrack.transactions.application.port.out.IngestionStore.Stored;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UserProfile;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.transaction.support.TransactionOperations;

/**
 * As transações que vêm de fora. A trava segue a ordem do resto do módulo: primeiro as categorias do lote inteiro,
 * depois as linhas que já existem, pelo id, e por último as contas, pelo id, cada uma movida uma vez. As novas entram na
 * ordem do id externo, para dois lotes iguais não se esperarem em cruz. A trilha e o outbox levam só ids.
 */
public final class IngestionService implements IngestTransactions {

    private static final String SEM_NOME = "Sem nome no extrato";
    private static final LocalDate PRIMEIRO_DIA = LocalDate.of(1900, 1, 1);
    /** Folga maior que qualquer fuso, para recusar antes de converter o que o {@code LocalDate} não representa. */
    private static final Duration FOLGA_DE_FUSO = Duration.ofDays(2);
    private static final int ANOS_ADIANTE = 5;
    private static final int DIGITOS_INTEIROS = 15;
    /** Cabe no índice único do banco com folga; o id de um provedor é bem menor. */
    private static final int ID_EXTERNO_MAXIMO = 500;

    private final IngestionStore linhas;
    private final FindAccount contas;
    private final MoveBalance saldos;
    private final Categorizer motor;
    private final FindProfile perfis;
    private final TrilhaDeAuditoria trilha;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionOperations transacao;

    public IngestionService(IngestionStore linhas, FindAccount contas, MoveBalance saldos, Categorizer motor,
            FindProfile perfis, TrilhaDeAuditoria trilha, Outbox outbox, Clock clock,
            TransactionOperations transacao) {
        this.linhas = Objects.requireNonNull(linhas);
        this.contas = Objects.requireNonNull(contas);
        this.saldos = Objects.requireNonNull(saldos);
        this.motor = Objects.requireNonNull(motor);
        this.perfis = Objects.requireNonNull(perfis);
        this.trilha = Objects.requireNonNull(trilha);
        this.outbox = Objects.requireNonNull(outbox);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public Report ingest(Batch batch) {
        return transacao.execute(status -> ingerir(batch));
    }

    @Override
    public int withdraw(Window window) {
        return transacao.execute(status -> linhas
                .withdraw(window.userId(), window.connectionId(), window.since(), window.seen(), agora())
                .size());
    }

    /** O item válido, com o texto já limpo e a categoria que as regras dão a ele. */
    private record Entrada(String idExterno, UUID conta, Money valor,
            com.fintrack.transactions.domain.Direction sentido, Transaction.Status estado, Instant quando,
            String descricao, String estabelecimento, Categorizer.Match sugerida) {

        Entrada com(Categorizer.Match categoria) {
            return new Entrada(idExterno, conta, valor, sentido, estado, quando, descricao, estabelecimento,
                    categoria);
        }

        UUID categoria() {
            return sugerida == null ? null : sugerida.categoryId();
        }

        Transaction.CategorySource origemDaCategoria() {
            return sugerida == null ? Transaction.CategorySource.NONE : TransactionService.origemDe(sugerida.source());
        }
    }

    /** O que se compara entre origens, fora o texto. */
    private record Grupo(UUID conta, LocalDate dia, BigDecimal valor,
            com.fintrack.transactions.domain.Direction sentido) {
    }

    private record Parecida(Candidate candidata, String texto) {

        Transaction transacao() {
            return candidata.stored().transaction();
        }
    }

    /** O andamento de um lote. */
    private static final class Lote {

        private final UUID dono;
        private final UUID conexao;
        private final Transaction.Origin origem;
        private final ZoneId fuso;
        private final Instant agora;
        /** O que muda em cada conta, na ordem de trava; a conta com linha nova está aqui mesmo sem nada a somar. */
        private final Map<UUID, Money> contas = new TreeMap<>(Comparator.comparing(UUID::toString));
        private final Map<Grupo, List<Parecida>> parecidas = new HashMap<>();
        /** As linhas travadas que já têm a chave de um item. */
        private final Map<Key, Stored> existentes = new HashMap<>();
        /** Se o que faltava já foi procurado de novo, depois da trava do começo. */
        private boolean relidas;
        private int criadas;
        private int atualizadas;
        private int iguais;
        private int suspeitas;
        private int recusadas;

        private Lote(Batch batch, ZoneId fuso, Instant agora) {
            this.dono = batch.userId();
            this.conexao = batch.connectionId();
            this.origem = batch.origin();
            this.fuso = fuso;
            this.agora = agora;
        }

        /** Com conexão a chave não tem a conta: a linha é achada também quando o item traz outra. */
        private Key chave(UUID conta, String idExterno) {
            return new Key(conexao == null ? conta : null, idExterno);
        }

        private Stored existente(Entrada entrada) {
            return existentes.get(chave(entrada.conta(), entrada.idExterno()));
        }

        /** A lista pode ter sido descartada pela volta de uma retirada. */
        private void tirar(Grupo grupo, Parecida usada) {
            parecidas.getOrDefault(grupo, new ArrayList<>()).remove(usada);
        }

        private void somar(UUID conta, Money delta) {
            contas.merge(conta, delta, Money::add);
        }

        private Report relatorio() {
            return new Report(criadas, atualizadas, iguais, suspeitas, recusadas);
        }
    }

    private Report ingerir(Batch batch) {
        Optional<UserProfile> perfil = perfis.find(batch.userId());
        if (perfil.isEmpty()) {
            // sem o fuso da pessoa não há como saber o dia de nada
            return new Report(0, 0, 0, 0, batch.items().size());
        }
        Lote lote = new Lote(batch, ZoneId.of(perfil.get().timezone()), agora());
        // o lote inteiro categorizado antes da primeira linha travada: excluir categoria trava nessa ordem
        List<Entrada> entradas = validas(batch, lote).stream()
                .map(entrada -> categorizada(lote.dono, entrada))
                .sorted(Comparator.comparing(Entrada::idExterno).thenComparing(e -> e.conta().toString()))
                .toList();
        lote.existentes.putAll(travar(lote, entradas));
        for (int i = 0; i < entradas.size(); i++) {
            Entrada entrada = entradas.get(i);
            Stored atual = lote.existente(entrada);
            if (atual == null) {
                criar(lote, entradas.subList(i, entradas.size()));
            } else {
                rever(lote, entrada, atual);
            }
        }
        lote.contas.forEach((conta, delta) -> {
            if (!saldos.move(lote.dono, conta, delta)) {
                throw new ConflitoException();
            }
        });
        return lote.relatorio();
    }

    /** Conta como recusado o que não serve, e como igual o id que o lote repete: vale o último. */
    private List<Entrada> validas(Batch batch, Lote lote) {
        Map<Key, Item> unicos = new LinkedHashMap<>();
        for (Item item : batch.items()) {
            if (!idAceito(item.externalId())) {
                lote.recusadas++;
            } else if (unicos.put(lote.chave(item.accountId(), item.externalId()), item) != null) {
                lote.iguais++;
            }
        }
        LocalDate ultimoDia = LocalDate.ofInstant(lote.agora, lote.fuso).plusYears(ANOS_ADIANTE);
        Map<UUID, Optional<AccountView>> lidas = new HashMap<>();
        List<Entrada> validas = new ArrayList<>(unicos.size());
        for (Item item : unicos.values()) {
            Optional<AccountView> conta = item.accountId() == null ? Optional.empty()
                    : lidas.computeIfAbsent(item.accountId(), id -> contas.find(lote.dono, id));
            if (conta.isEmpty() || !serve(lote, item, conta.get(), ultimoDia)) {
                lote.recusadas++;
                continue;
            }
            String descricao = TextoDoExtrato.limpar(item.description());
            String estabelecimento = TextoDoExtrato.limpar(item.merchantName());
            validas.add(new Entrada(item.externalId(), item.accountId(), item.amount(),
                    com.fintrack.transactions.domain.Direction.valueOf(item.direction().name()), item.status(),
                    item.bookedAt().truncatedTo(ChronoUnit.MICROS), descricao.isEmpty() ? SEM_NOME : descricao,
                    estabelecimento.isEmpty() ? null : estabelecimento, null));
        }
        return validas;
    }

    private static boolean idAceito(String idExterno) {
        // o Postgres não guarda U+0000, e o surrogate sem par não volta igual dele
        return idExterno != null && !idExterno.isBlank() && idExterno.length() <= ID_EXTERNO_MAXIMO
                && idExterno.codePoints().noneMatch(p -> p == 0 || Character.getType(p) == Character.SURROGATE);
    }

    private static boolean serve(Lote lote, Item item, AccountView conta, LocalDate ultimoDia) {
        if (item.amount() == null || item.direction() == null || item.status() == null || item.bookedAt() == null) {
            return false;
        }
        // o arquivo não entra em conta conectada, que o banco já alimenta
        if (!Objects.equals(conta.bankConnectionId(), lote.conexao)) {
            return false;
        }
        BigDecimal valor = item.amount().amount();
        return conta.openingBalance().currency().equals(item.amount().currency()) && valor.signum() > 0
                && valor.precision() - valor.scale() <= DIGITOS_INTEIROS
                && diaAceito(item.bookedAt(), lote.fuso, ultimoDia);
    }

    private static boolean diaAceito(Instant quando, ZoneId fuso, LocalDate ultimoDia) {
        if (quando.isBefore(PRIMEIRO_DIA.atStartOfDay(ZoneOffset.UTC).toInstant().minus(FOLGA_DE_FUSO))
                || quando.isAfter(ultimoDia.atStartOfDay(ZoneOffset.UTC).toInstant().plus(FOLGA_DE_FUSO))) {
            return false;
        }
        LocalDate dia = LocalDate.ofInstant(quando, fuso);
        return !dia.isBefore(PRIMEIRO_DIA) && !dia.isAfter(ultimoDia);
    }

    private Entrada categorizada(UUID dono, Entrada entrada) {
        Category.Kind tipo = entrada.sentido() == com.fintrack.transactions.domain.Direction.DEBIT
                ? Category.Kind.EXPENSE
                : Category.Kind.INCOME;
        return entrada.com(motor
                .categorize(new Categorizer.Text(dono, entrada.estabelecimento(), entrada.descricao()), tipo)
                .orElse(null));
    }

    private Map<Key, Stored> travar(Lote lote, List<Entrada> entradas) {
        Map<Key, Stored> achadas = new HashMap<>();
        if (entradas.isEmpty()) {
            return achadas;
        }
        List<Key> chaves = entradas.stream().map(e -> new Key(e.conta(), e.idExterno())).toList();
        for (Stored linha : linhas.lock(lote.dono, lote.conexao, chaves)) {
            achadas.put(lote.chave(linha.transaction().accountId(), linha.externalId()), linha);
        }
        return achadas;
    }

    /**
     * O que outro pedido gravou depois da trava do começo. Todas as que faltam num comando só, para serem travadas pelo id
     * como lá: uma a uma, na ordem do lote, cruzaria com quem trava o mesmo lote inteiro.
     */
    private void travarAsQueFaltam(Lote lote, List<Entrada> restantes) {
        lote.existentes.putAll(travar(lote, restantes.stream().filter(e -> lote.existente(e) == null).toList()));
        lote.relidas = true;
    }

    /** O primeiro de {@code restantes} não tinha linha quando o lote travou as suas. */
    private void criar(Lote lote, List<Entrada> restantes) {
        Entrada entrada = restantes.get(0);
        Grupo grupo = new Grupo(entrada.conta(), LocalDate.ofInstant(entrada.quando(), lote.fuso),
                entrada.valor().amount(), entrada.sentido());
        String texto = TextNormalizer.normalize(entrada.descricao());
        if (lote.conexao != null && adotou(lote, restantes, grupo, texto)) {
            return;
        }
        // entre origens: o banco compara com o manual e o arquivo; o arquivo, com tudo que não é do formato dele
        Optional<Parecida> alvo = primeira(lote, entrada, grupo, texto,
                p -> !p.candidata().stored().deleted() && !p.candidata().suspected()
                        && p.transacao().origin() != lote.origem);
        Transaction nova = new Transaction(UuidCreator.getTimeOrderedEpoch(lote.agora), entrada.conta(),
                entrada.valor(), entrada.sentido(), entrada.estado(), entrada.quando(), entrada.descricao(),
                entrada.estabelecimento(), entrada.categoria(), entrada.origemDaCategoria(), lote.origem, null, false,
                lote.agora, 0, List.of(), null, null, null);
        boolean gravou = linhas.insert(lote.dono,
                new Stored(nova, lote.conexao, entrada.idExterno(), false, false),
                alvo.map(p -> p.transacao().id()).orElse(null));
        if (!gravou) {
            travarAsQueFaltam(lote, restantes);
            Stored deOutroPedido = lote.existente(entrada);
            if (deOutroPedido == null) {
                lote.iguais++;
            } else {
                rever(lote, entrada, deOutroPedido);
            }
            return;
        }
        if (alvo.isPresent()) {
            // uma linha participa de uma suspeita só
            lote.tirar(grupo, alvo.get());
            lote.suspeitas++;
        }
        lote.criadas++;
        lote.somar(entrada.conta(), TransactionService.noSaldo(nova));
        anunciar(lote.dono, nova);
    }

    /**
     * A conta que trocou de conexão: a linha do provedor que veio de outra é a mesma transação, e passa à conexão e ao id
     * novos. A que a pessoa apagou continua apagada.
     */
    private boolean adotou(Lote lote, List<Entrada> restantes, Grupo grupo, String texto) {
        Entrada entrada = restantes.get(0);
        while (true) {
            Optional<Parecida> antiga = primeira(lote, entrada, grupo, texto,
                    p -> p.transacao().origin() == Transaction.Origin.AGGREGATOR
                            && !lote.conexao.equals(p.candidata().stored().connectionId()));
            if (antiga.isEmpty()) {
                return false;
            }
            // o mesmo lote em outro pedido pode ter adotado uma igual: o id novo já existiria
            if (!lote.relidas) {
                travarAsQueFaltam(lote, restantes);
            }
            Stored jaGravada = lote.existente(entrada);
            if (jaGravada != null) {
                rever(lote, entrada, jaGravada);
                return true;
            }
            Stored velha = antiga.get().candidata().stored();
            Stored passada = new Stored(velha.transaction(), lote.conexao, entrada.idExterno(), velha.deleted(),
                    velha.withdrawn());
            boolean apagada = velha.deleted() && !velha.withdrawn();
            boolean gravou = apagada
                    ? linhas.update(lote.dono, passada, velha.transaction().version(), lote.agora)
                    : aplicar(lote, velha, passada, doProvedor(passada.transaction(), entrada));
            if (gravou) {
                lote.tirar(grupo, antiga.get());
                if (apagada) {
                    lote.iguais++;
                } else {
                    lote.atualizadas++;
                }
                return true;
            }
            // a linha mudou depois da leitura: lê tudo de novo
            lote.parecidas.remove(grupo);
            lote.relidas = false;
        }
    }

    /** As de texto igual que passam no filtro: a viva antes da excluída, e então pelo id. */
    private Optional<Parecida> primeira(Lote lote, Entrada entrada, Grupo grupo, String texto,
            Predicate<Parecida> filtro) {
        return lote.parecidas.computeIfAbsent(grupo, g -> lerParecidas(lote, entrada, g)).stream()
                .filter(p -> p.texto().equals(texto))
                .filter(filtro)
                .min(Comparator.comparing((Parecida p) -> p.candidata().stored().deleted())
                        .thenComparing(p -> p.transacao().id().toString()));
    }

    private List<Parecida> lerParecidas(Lote lote, Entrada entrada, Grupo grupo) {
        return new ArrayList<>(linhas
                .candidates(lote.dono, grupo.conta(), grupo.dia().atStartOfDay(lote.fuso).toInstant(),
                        grupo.dia().plusDays(1).atStartOfDay(lote.fuso).toInstant(), entrada.valor(), grupo.sentido())
                .stream()
                .map(c -> new Parecida(c, TextNormalizer.normalize(c.stored().transaction().description())))
                .toList());
    }

    /** A linha que já existe com a chave do item. */
    private void rever(Lote lote, Entrada entrada, Stored atual) {
        // apagada pela pessoa não muda nem volta
        if (atual.deleted() && !atual.withdrawn()) {
            lote.iguais++;
            return;
        }
        Transaction antes = atual.transaction();
        boolean outraConta = !antes.accountId().equals(entrada.conta());
        if (outraConta || !antes.amount().currency().equals(entrada.valor().currency())) {
            lote.recusadas++;
            return;
        }
        if (lote.conexao == null) {
            // o arquivo nunca muda a linha; o id reaproveitado em outro gasto precisa aparecer como recusa
            boolean mesma = antes.amount().equals(entrada.valor()) && antes.direction() == entrada.sentido()
                    && LocalDate.ofInstant(antes.bookedAt(), lote.fuso)
                            .equals(LocalDate.ofInstant(entrada.quando(), lote.fuso));
            if (mesma) {
                lote.iguais++;
            } else {
                lote.recusadas++;
            }
            return;
        }
        Transaction depois = doProvedor(antes, entrada);
        if (!atual.withdrawn() && semMudanca(antes, depois)) {
            lote.iguais++;
            return;
        }
        if (!aplicar(lote, atual, atual, depois)) {
            throw new ConflitoException();
        }
        lote.atualizadas++;
    }

    /** Grava o que o provedor diz, devolve a retirada às listas e anota no saldo só a diferença. */
    private boolean aplicar(Lote lote, Stored antes, Stored chave, Transaction depois) {
        Stored mudada = new Stored(depois, chave.connectionId(), chave.externalId(), false, false);
        if (!linhas.update(lote.dono, mudada, antes.transaction().version(), lote.agora)) {
            return false;
        }
        if (antes.deleted()) {
            // a que volta pode ocupar de novo a linha que ela aponta: o que foi lido antes não vale mais
            lote.parecidas.clear();
        }
        Money novo = TransactionService.noSaldo(depois);
        Money diferenca = antes.deleted() ? novo : novo.subtract(TransactionService.noSaldo(antes.transaction()));
        // a que volta trava a conta mesmo sem nada a somar, como a nova: enquanto fora, a conta podia ser excluída
        if (antes.deleted() || diferenca.amount().signum() != 0) {
            lote.somar(depois.accountId(), diferenca);
        }
        return true;
    }

    /**
     * Valor, sentido, data, textos e estado são do provedor; o resto é da pessoa. A efetivada ignora inteira a versão
     * pendente, para o resultado não depender da ordem das mensagens.
     */
    private static Transaction doProvedor(Transaction atual, Entrada entrada) {
        if (atual.status() == Transaction.Status.POSTED && entrada.estado() == Transaction.Status.PENDING) {
            return atual;
        }
        // o sentido novo pede outra categoria; «Transferência» vale nos dois
        boolean recategoriza = atual.direction() != entrada.sentido()
                && !TransactionService.CATEGORIA_DE_TRANSFERENCIA.equals(atual.categoryId());
        return new Transaction(atual.id(), atual.accountId(), entrada.valor(), entrada.sentido(), entrada.estado(),
                entrada.quando(), entrada.descricao(), entrada.estabelecimento(),
                recategoriza ? entrada.categoria() : atual.categoryId(),
                recategoriza ? entrada.origemDaCategoria() : atual.categorySource(), atual.origin(), atual.notes(),
                atual.international(), atual.createdAt(), atual.version(), atual.tags(), atual.transferGroupId(),
                atual.installment(), atual.occurrence());
    }

    private static boolean semMudanca(Transaction antes, Transaction depois) {
        return antes.amount().equals(depois.amount()) && antes.direction() == depois.direction()
                && antes.status() == depois.status() && antes.bookedAt().equals(depois.bookedAt())
                && antes.description().equals(depois.description())
                && Objects.equals(antes.merchantName(), depois.merchantName());
    }

    private void anunciar(UUID dono, Transaction nova) {
        trilha.registrar(new EventoDeAuditoria(null, "TRANSACTION_CREATED", "transaction", nova.id(), null, null));
        outbox.append(TransactionService.criada(dono, nova));
    }

    // o banco guarda microssegundos
    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
