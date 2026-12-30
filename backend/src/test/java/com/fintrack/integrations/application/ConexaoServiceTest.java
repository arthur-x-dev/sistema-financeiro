package com.fintrack.integrations.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.application.port.in.StartConnection;
import com.fintrack.integrations.application.port.out.ConnectionStore;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.ConnectionRequest;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ConnectionState;
import com.fintrack.integrations.domain.port.ConsentExpiredException;
import com.fintrack.integrations.domain.port.ConsentRevokedException;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.Cursor;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.integrations.domain.port.ExternalAccount;
import com.fintrack.integrations.domain.port.Handoff;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.ConsentOverview;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.ConsentState;
import com.fintrack.users.application.port.in.ConsentStatus;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0064: as duas transações do começo da conexão, sem banco. Cada passo anota em que transação aconteceu. */
class ConexaoServiceTest {

    private static final UUID PESSOA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID INSTITUICAO = UUID.fromString("019b76da-a800-7000-8000-000000000001");
    private static final URI VOLTA = URI.create("http://localhost:8088/conexoes");
    private static final Handoff HANDOFF = new Handoff(Handoff.Type.REDIRECT,
            URI.create("https://provedor.exemplo/test-handoff-unico"), null, Instant.parse("2099-01-01T00:00:00Z"));
    private static final ConnectionCredential CREDENCIAL = new ConnectionCredential("test-credencial-unica");

    /** 0 fora de transação; senão, o número da transação aberta. */
    private int transacaoAtual;
    private int transacoes;
    private final List<String> passos = new ArrayList<>();
    private final List<EventoDeAuditoria> trilha = new ArrayList<>();
    private final List<OutboxEvent> eventos = new ArrayList<>();
    private final Lembranca lembranca = new Lembranca();
    private final List<ConnectionRequest> pedidos = new ArrayList<>();

    private ConsentStatus consentimento = ConsentStatus.GRANTED;
    private boolean ativo = true;
    private Supplier<ConnectionStart> provedor = () -> new ConnectionStart("test-ref", CREDENCIAL, HANDOFF);
    private boolean comConector = true;
    private boolean comCofre = true;

    private void passo(String nome) {
        passos.add(transacaoAtual + ":" + nome);
    }

    private final class Lembranca implements ConnectionStore {

        private final Map<UUID, ConnectionView> linhas = new LinkedHashMap<>();
        private EncryptedCredential cifrada;
        private String referencia;
        private String motivo;
        private boolean aindaPendente = true;
        private boolean mudouPorOutro;
        private RuntimeException falhaAoGravarOComeco;

        @Override
        public void insert(UUID usuario, ConnectionView nova) {
            passo("insert");
            assertThat(usuario).isEqualTo(PESSOA);
            linhas.put(nova.id(), nova);
        }

        @Override
        public boolean saveStart(UUID id, String referenciaDoProvedor, EncryptedCredential credencial, Instant quando) {
            passo("saveStart");
            if (falhaAoGravarOComeco != null) {
                throw falhaAoGravarOComeco;
            }
            referencia = referenciaDoProvedor;
            cifrada = credencial;
            return aindaPendente;
        }

        @Override
        public boolean changeStatus(UUID id, ConnectionStatus de, ConnectionStatus para, String razao, Instant quando) {
            passo("changeStatus " + de + " " + para);
            if (mudouPorOutro) {
                return false;
            }
            motivo = razao;
            ConnectionView v = linhas.get(id);
            linhas.put(id, new ConnectionView(v.id(), v.institutionId(), v.provider(), para, razao,
                    v.consentExpiresAt(), v.lastSyncedAt(), v.createdAt()));
            return true;
        }

        @Override
        public Optional<ConnectionView> find(UUID usuario, UUID id) {
            return usuario.equals(PESSOA) ? Optional.ofNullable(linhas.get(id)) : Optional.empty();
        }

        @Override
        public Pagina<ConnectionView> list(UUID usuario, ConnectionStatus estado, PedidoDePagina pagina) {
            passo("list " + usuario + " " + estado);
            return Pagina.de(List.copyOf(linhas.values()), pagina, linhas.size());
        }
    }

    private final BankConnector conector = new BankConnector() {
        @Override
        public ProviderId provider() {
            return new ProviderId("test-provedor");
        }

        @Override
        public ConnectionStart startConnection(ConnectionRequest pedido) {
            passo("provedor");
            pedidos.add(pedido);
            return provedor.get();
        }

        @Override
        public ConnectionState fetchStatus(ConnectionAccess acesso) {
            throw new AssertionError("não é desta ficha");
        }

        @Override
        public List<ExternalAccount> fetchAccounts(ConnectionAccess acesso) {
            throw new AssertionError("não é desta ficha");
        }

        @Override
        public TransactionPage fetchTransactions(ConnectionAccess acesso, Instant desde, Cursor cursor) {
            throw new AssertionError("não é desta ficha");
        }

        @Override
        public void revoke(ConnectionAccess acesso) {
            throw new AssertionError("a revogação é da M-0069");
        }
    };

    private final CredentialCipher cofre = new CredentialCipher() {
        @Override
        public EncryptedCredential encrypt(UUID id, ConnectionCredential credencial) {
            return new EncryptedCredential("test-kid", (id + "|cifrado").getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public ConnectionCredential decrypt(UUID id, EncryptedCredential cifrada) {
            throw new AssertionError("começar não abre credencial");
        }
    };

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            assertThat(transacaoAtual).as("transação aninhada").isZero();
            transacaoAtual = ++transacoes;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                transacaoAtual = 0;
            }
        }
    };

    private final TestClock relogio = new TestClock();

    private ConnectionService servico() {
        return new ConnectionService(lembranca, comConector ? Optional.of(conector) : Optional.empty(),
                comCofre ? Optional.of(cofre) : Optional.empty(),
                usuario -> new ConsentOverview("v1", Arrays.stream(ConsentPurpose.values())
                        .map(f -> new ConsentState(f,
                                f == ConsentPurpose.BANK_SHARING ? consentimento : ConsentStatus.GRANTED, "v1", null,
                                null))
                        .toList()),
                id -> ativo ? Optional.of(new VerifiedUser(id, List.of("USER"), "test-carimbo")) : Optional.empty(),
                evento -> {
                    passo("trilha " + evento.acao());
                    trilha.add(evento);
                },
                evento -> {
                    passo("outbox");
                    eventos.add(evento);
                    return UUID.randomUUID();
                }, relogio, transacao, VOLTA);
    }

    private StartConnection.Result iniciar() {
        return servico().start(new StartConnection.Command(PESSOA, INSTITUICAO, "203.0.113.7"));
    }

    @Test
    void deve_gravar_pendente_chamar_o_provedor_fora_de_transacao_e_gravar_o_comeco_noutra() {
        // prova: a ordem das duas transações, a trilha e o evento na primeira · mata: chamada dentro de transação;
        // evento fora dela; credencial em claro; devolver outro id ao provedor
        StartConnection.Result r = iniciar();

        assertThat(passos).containsExactly("1:insert", "1:trilha BANK_CONNECTION_CREATED", "1:outbox", "0:provedor",
                "2:saveStart");
        UUID id = r.connection().id();
        assertThat(pedidos).containsExactly(new ConnectionRequest(id, INSTITUICAO, VOLTA));
        assertThat(r.handoff()).isEqualTo(HANDOFF);
        assertThat(r.connection().status()).isEqualTo(ConnectionStatus.PENDING);
        assertThat(r.connection().provider()).isEqualTo("test-provedor");
        assertThat(r.connection().createdAt()).isEqualTo(lembranca.linhas.get(id).createdAt())
                .isEqualTo(TestClock.INICIO.truncatedTo(ChronoUnit.MICROS));
        assertThat(lembranca.referencia).isEqualTo("test-ref");
        assertThat(new String(lembranca.cifrada.data(), StandardCharsets.UTF_8)).isEqualTo(id + "|cifrado");
        assertThat(trilha).singleElement().satisfies(e -> {
            assertThat(e.ator()).isEqualTo(PESSOA);
            assertThat(e.tipoDaEntidade()).isEqualTo("bank_connection");
            assertThat(e.idDaEntidade()).isEqualTo(id);
            assertThat(e.ip()).isEqualTo("203.0.113.7");
            assertThat(e.detalhes()).containsEntry("status", "PENDING").containsEntry("provider", "test-provedor");
        });
        assertThat(eventos).containsExactly(new OutboxEvent("BankConnection", id, "BankConnectionStatusChanged",
                Map.of("connectionId", id, "userId", PESSOA)));
        assertThat(trilha.toString() + eventos).doesNotContain("test-handoff", "test-credencial", "test-ref");
    }

    @Test
    void deve_gravar_o_comeco_sem_referencia_nem_credencial_quando_o_provedor_nao_as_da() {
        // prova: a porta permite as duas ausentes · mata: cifrar nulo (500)
        provedor = () -> new ConnectionStart(null, null, HANDOFF);

        iniciar();

        assertThat(lembranca.referencia).isNull();
        assertThat(lembranca.cifrada).isNull();
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,false", "false,false"})
    void deve_responder_indisponivel_sem_gravar_quando_falta_o_conector_ou_o_cofre(boolean conectorPresente,
            boolean cofrePresente) {
        // prova: seção 3.3 · mata: PENDING gravada antes de conferir; NPE (500)
        comConector = conectorPresente;
        comCofre = cofrePresente;

        assertThatThrownBy(this::iniciar).isInstanceOf(ServicoIndisponivelException.class);

        assertThat(passos).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = ConsentStatus.class, names = {"NOT_GRANTED", "REVOKED"})
    void deve_recusar_sem_consentimento_vigente(ConsentStatus situacao) {
        // prova: 409 sem linha nem chamada · mata: conferir outra finalidade; aceitar o revogado
        consentimento = situacao;

        assertThatThrownBy(this::iniciar).isInstanceOf(ConflitoException.class);

        assertThat(passos).isEmpty();
    }

    @Test
    void deve_recusar_quem_ja_nao_esta_ativo() {
        // prova: token ainda válido de quem pediu a exclusão · mata: não perguntar pelo usuário
        ativo = false;

        assertThatThrownBy(this::iniciar).isInstanceOf(ConflitoException.class);

        assertThat(passos).isEmpty();
    }

    static List<Object[]> falhas() {
        return List.of(
                new Object[] {new ProviderUnavailableException(), "PROVIDER_UNAVAILABLE"},
                new Object[] {new InvalidPayloadException(), "PROVIDER_INVALID_RESPONSE"},
                new Object[] {new ConsentExpiredException(), "PROVIDER_REJECTED"},
                new Object[] {new ConsentRevokedException(), "PROVIDER_REJECTED"});
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("falhas")
    void deve_marcar_erro_com_o_motivo_na_mesma_transacao_da_trilha_e_do_evento(RuntimeException falha,
            String motivo) {
        // prova: cada erro da porta vira ERROR e 503 · mata: tratar só a indisponibilidade; motivo trocado; evento ou
        // trilha fora da transação da mudança
        provedor = () -> {
            throw falha;
        };

        assertThatThrownBy(this::iniciar).isInstanceOf(ServicoIndisponivelException.class);

        assertThat(passos).containsExactly("1:insert", "1:trilha BANK_CONNECTION_CREATED", "1:outbox", "0:provedor",
                "2:changeStatus PENDING ERROR", "2:trilha BANK_CONNECTION_STATUS_CHANGED", "2:outbox");
        assertThat(lembranca.motivo).isEqualTo(motivo);
        assertThat(trilha.get(1).detalhes()).containsEntry("previousStatus", "PENDING")
                .containsEntry("status", "ERROR").containsEntry("reason", motivo);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void deve_gravar_revogada_com_a_credencial_quando_a_pessoa_muda_de_ideia_no_meio(boolean retirouOConsentimento) {
        // prova: a segunda transação confere de novo · mata: conferir só na primeira; perder a credencial emitida;
        // devolver o handoff
        provedor = () -> {
            if (retirouOConsentimento) {
                consentimento = ConsentStatus.REVOKED;
            } else {
                ativo = false;
            }
            return new ConnectionStart("test-ref", CREDENCIAL, HANDOFF);
        };

        assertThatThrownBy(this::iniciar).isInstanceOf(ConflitoException.class);

        assertThat(passos).containsExactly("1:insert", "1:trilha BANK_CONNECTION_CREATED", "1:outbox", "0:provedor",
                "2:saveStart", "2:changeStatus PENDING REVOKED", "2:trilha BANK_CONNECTION_STATUS_CHANGED",
                "2:outbox");
        assertThat(lembranca.motivo).isEqualTo("CONSENT_WITHDRAWN");
        assertThat(lembranca.cifrada).isNotNull();
    }

    @Test
    void deve_recusar_sem_mudar_estado_quando_a_conexao_ja_nao_esta_pendente() {
        // prova: a segunda gravação é condicional · mata: sobrescrever o que outro mudou; devolver o handoff
        lembranca.aindaPendente = false;

        assertThatThrownBy(this::iniciar).isInstanceOf(ConflitoException.class);

        assertThat(passos).containsExactly("1:insert", "1:trilha BANK_CONNECTION_CREATED", "1:outbox", "0:provedor",
                "2:saveStart");
    }

    @Test
    void deve_deixar_pendente_quando_a_segunda_gravacao_falha() {
        // prova: queda depois do aceite deixa PENDING, que expira (M-0069) · mata: marcar ERROR por falha do nosso
        // banco; engolir a falha e devolver o handoff
        lembranca.falhaAoGravarOComeco = new IllegalStateException("test-banco-fora");

        assertThatThrownBy(this::iniciar).isSameAs(lembranca.falhaAoGravarOComeco);

        assertThat(passos).containsExactly("1:insert", "1:trilha BANK_CONNECTION_CREATED", "1:outbox", "0:provedor",
                "2:saveStart");
    }

    @Test
    void deve_calar_a_trilha_e_o_evento_quando_o_erro_ja_nao_muda_o_estado() {
        // prova (confronto): sem transição, nada é anunciado · mata: trilha e evento gravados sem a linha ter mudado
        lembranca.mudouPorOutro = true;
        provedor = () -> {
            throw new ProviderUnavailableException();
        };

        assertThatThrownBy(this::iniciar).isInstanceOf(ServicoIndisponivelException.class);

        assertThat(passos).containsExactly("1:insert", "1:trilha BANK_CONNECTION_CREATED", "1:outbox", "0:provedor",
                "2:changeStatus PENDING ERROR");
    }

    @Test
    void deve_ler_e_listar_pelo_dono_e_nomear_o_provedor_ligado() {
        // prova: as leituras repassam dono e filtro · mata: busca sem o dono; filtro perdido; provedor fixo
        UUID id = iniciar().connection().id();
        passos.clear();

        assertThat(servico().find(PESSOA, id)).map(ConnectionView::id).contains(id);
        assertThat(servico().find(UUID.randomUUID(), id)).isEmpty();
        servico().list(PESSOA, ConnectionStatus.ERROR, PedidoDePagina.de(0, 20, "createdAt,desc",
                java.util.Set.of("createdAt")));
        assertThat(passos).containsExactly("0:list " + PESSOA + " ERROR");
        assertThat(servico().providers()).containsExactly(new ProviderId("test-provedor"));
        comConector = false;
        assertThat(servico().providers()).isEmpty();
    }
}
