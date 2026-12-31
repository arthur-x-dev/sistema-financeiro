package com.fintrack.integrations.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.application.port.out.LinkedConnections;
import com.fintrack.integrations.application.port.out.WebhookStore;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.WebhookStatus;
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
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.messaging.PermanentMessageException;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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

/** M-0068: o consumidor: ligar o aviso à conexão, pedir a sincronização ou consultar o estado. */
class WebhookProcessingServiceTest {

    private static final UUID EVENTO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CONEXAO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final Instant PRAZO = Instant.parse("2099-01-01T00:00:00Z");

    private final TestClock relogio = new TestClock();
    private final List<String> passos = new ArrayList<>();
    private final List<OutboxEvent> publicados = new ArrayList<>();
    private final List<EventoDeAuditoria> trilha = new ArrayList<>();
    private VerifiedWebhook.Type tipo = VerifiedWebhook.Type.CONNECTION_CHANGED;
    private WebhookStatus situacao = WebhookStatus.RECEIVED;
    private int tentativas;
    private String erro;
    private boolean existeEvento = true;
    private ConnectionStatus local = ConnectionStatus.ACTIVE;
    private boolean conhecida = true;
    private boolean ninguemMexeu = true;
    private String motivo;
    private Instant prazoGravado;
    private Supplier<ConnectionState> provedor = () -> new ConnectionState(ConnectionStatus.ACTIVE, PRAZO);
    private int consultas;
    private int transacao;
    private int transacoes;

    private final WebhookStore store = new WebhookStore() {
        @Override
        public boolean insert(UUID id, String provider, VerifiedWebhook event, Instant receivedAt) {
            throw new AssertionError("o consumidor não grava aviso");
        }

        @Override
        public Optional<Pending> startAttempt(UUID id) {
            assertThat(id).isEqualTo(EVENTO);
            if (!existeEvento) {
                return Optional.empty();
            }
            tentativas++;
            if (situacao == WebhookStatus.RECEIVED) {
                situacao = WebhookStatus.PUBLISHED;
            }
            return Optional.of(new Pending("test-provedor", tipo, "test-ref", situacao, tentativas));
        }

        @Override
        public void link(UUID id, UUID connectionId, UUID userId) {
            assertThat(connectionId).isEqualTo(CONEXAO);
            assertThat(userId).isEqualTo(DONO);
            passos.add(transacao + ":link");
        }

        @Override
        public void finish(UUID id, WebhookStatus status, String error) {
            situacao = status;
            erro = error;
            passos.add(transacao + ":finish " + status);
        }

        @Override
        public int deleteReceivedBefore(Instant cutoff) {
            passos.add("apagar antes de " + cutoff.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
            return 7;
        }
    };

    private final LinkedConnections conexoes = new LinkedConnections() {
        @Override
        public Optional<Linked> findByRef(String provider, String providerRef) {
            assertThat(provider).isEqualTo("test-provedor");
            assertThat(providerRef).isEqualTo("test-ref");
            return conhecida ? Optional.of(new Linked(CONEXAO, DONO, local,
                    new EncryptedCredential("test-kid", "test-cifrado".getBytes(StandardCharsets.UTF_8))))
                    : Optional.empty();
        }

        @Override
        public boolean update(UUID id, ConnectionStatus from, ConnectionStatus to, String reason,
                Instant consentExpiresAt, Instant when) {
            assertThat(from).isEqualTo(local);
            passos.add(transacao + ":update " + to);
            motivo = reason;
            prazoGravado = consentExpiresAt;
            return ninguemMexeu;
        }
    };

    private final BankConnector conector = new BankConnector() {
        @Override
        public ProviderId provider() {
            return new ProviderId("test-provedor");
        }

        @Override
        public ConnectionStart startConnection(ConnectionRequest pedido) {
            throw new AssertionError("o aviso não começa conexão");
        }

        @Override
        public ConnectionState fetchStatus(ConnectionAccess acesso) {
            assertThat(transacao).as("HTTP fora de transação").isZero();
            assertThat(acesso.providerRef()).isEqualTo("test-ref");
            assertThat(acesso.credential().value()).isEqualTo("test-credencial-" + CONEXAO);
            consultas++;
            return provedor.get();
        }

        @Override
        public List<ExternalAccount> fetchAccounts(ConnectionAccess acesso) {
            throw new AssertionError("a busca é da M-0067");
        }

        @Override
        public TransactionPage fetchTransactions(ConnectionAccess acesso, Instant desde, Cursor cursor) {
            throw new AssertionError("a busca é da M-0067");
        }

        @Override
        public void revoke(ConnectionAccess acesso) {
            throw new AssertionError("a revogação é da M-0069");
        }
    };

    private final CredentialCipher cofre = new CredentialCipher() {
        @Override
        public EncryptedCredential encrypt(UUID id, ConnectionCredential credencial) {
            throw new AssertionError("o aviso não cifra");
        }

        @Override
        public ConnectionCredential decrypt(UUID id, EncryptedCredential cifrada) {
            return new ConnectionCredential("test-credencial-" + id);
        }
    };

    private final TransactionOperations transacional = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            transacao = ++transacoes;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                transacao = 0;
            }
        }
    };

    private WebhookProcessingService servico() {
        return new WebhookProcessingService(store, conexoes, Optional.of(conector), Optional.of(cofre), evento -> {
            passos.add(transacao + ":trilha");
            trilha.add(evento);
        }, evento -> {
            passos.add(transacao + ":outbox " + evento.eventType());
            publicados.add(evento);
            return UUID.randomUUID();
        }, relogio, transacional);
    }

    private void processar() {
        servico().process(EVENTO);
    }

    private static OutboxEvent pedidoDeSincronizacao() {
        return new OutboxEvent("BankConnection", CONEXAO, "integrations.sync-requested",
                Map.of("connectionId", CONEXAO, "userId", DONO));
    }

    private static List<String> naMesmaTransacao(List<String> passos) {
        return passos.stream().map(p -> p.substring(0, p.indexOf(':'))).distinct().toList();
    }

    @ParameterizedTest
    @EnumSource(value = ConnectionStatus.class, names = "REVOKED", mode = EnumSource.Mode.EXCLUDE)
    void deve_pedir_a_sincronizacao_de_quem_nao_foi_revogada(ConnectionStatus estado) {
        // prova: transactions.available liga o dono e pede a busca pela fila, sem chamar o provedor; quem decide se o
        // estado sincroniza é a M-0067 · mata: buscar aqui; pedir fora da transação do PROCESSED; filtrar por ACTIVE
        tipo = VerifiedWebhook.Type.TRANSACTIONS_AVAILABLE;
        local = estado;

        processar();

        assertThat(publicados).containsExactly(pedidoDeSincronizacao());
        assertThat(passos).containsExactlyInAnyOrder("1:link", "1:outbox integrations.sync-requested",
                "1:finish PROCESSED");
        assertThat(consultas).isZero();
    }

    @ParameterizedTest
    @EnumSource(VerifiedWebhook.Type.class)
    void deve_encerrar_sem_nada_o_aviso_de_conexao_revogada(VerifiedWebhook.Type qual) {
        // prova: REVOKED é final · mata: consultar ou sincronizar conexão revogada
        tipo = qual;
        local = ConnectionStatus.REVOKED;

        processar();

        assertThat(situacao).isEqualTo(WebhookStatus.PROCESSED);
        assertThat(publicados).isEmpty();
        assertThat(consultas).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "PENDING,ACTIVE,ACTIVE,,true", "EXPIRED,ACTIVE,ACTIVE,,true", "ERROR,ACTIVE,ACTIVE,,true",
        "ACTIVE,EXPIRED,EXPIRED,CONSENT_EXPIRED,false", "ERROR,EXPIRED,EXPIRED,CONSENT_EXPIRED,false",
        "PENDING,EXPIRED,ERROR,CONSENT_EXPIRED,false",
        "PENDING,REVOKED,REVOKED,PROVIDER_REVOKED,false", "ACTIVE,REVOKED,REVOKED,PROVIDER_REVOKED,false",
        "EXPIRED,REVOKED,REVOKED,PROVIDER_REVOKED,false", "ERROR,REVOKED,REVOKED,PROVIDER_REVOKED,false"})
    void deve_aplicar_a_transicao_do_dominio_com_trilha_e_evento(ConnectionStatus antes, ConnectionStatus provedorDiz,
            ConnectionStatus depois, String razao, boolean sincroniza) {
        // prova: o estado de agora, pelas transições da M-0059, com trilha e outbox como na M-0064 · mata: aplicar o
        // estado do provedor direto (PENDING vencida como EXPIRED estoura o domínio); sem motivo; sincronizar quem não
        // está ACTIVE
        local = antes;
        provedor = () -> new ConnectionState(provedorDiz, PRAZO);

        processar();

        assertThat(motivo).isEqualTo(razao);
        assertThat(prazoGravado).isEqualTo(PRAZO);
        assertThat(trilha).singleElement().satisfies(t -> {
            assertThat(t.acao()).isEqualTo("BANK_CONNECTION_STATUS_CHANGED");
            assertThat(t.tipoDaEntidade()).isEqualTo("bank_connection");
            assertThat(t.idDaEntidade()).isEqualTo(CONEXAO);
            assertThat(t.ator()).isEqualTo(DONO);
            assertThat(t.ip()).isNull();
            assertThat(t.detalhes()).containsEntry("previousStatus", antes.name())
                    .containsEntry("status", depois.name()).containsEntry("provider", "test-provedor");
            assertThat(t.detalhes().get("reason")).isEqualTo(razao);
        });
        List<OutboxEvent> esperados = new ArrayList<>(List.of(new OutboxEvent("BankConnection", CONEXAO,
                "BankConnectionStatusChanged", Map.of("connectionId", CONEXAO, "userId", DONO))));
        if (sincroniza) {
            esperados.add(pedidoDeSincronizacao());
        }
        assertThat(publicados).containsExactlyInAnyOrderElementsOf(esperados);
        assertThat(situacao).isEqualTo(WebhookStatus.PROCESSED);
        assertThat(passos).contains("1:update " + depois, "1:finish PROCESSED");
        assertThat(naMesmaTransacao(passos)).containsExactly("1");
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,ACTIVE", "PENDING,PENDING", "ACTIVE,PENDING", "ERROR,PENDING", "EXPIRED,EXPIRED"})
    void deve_nao_registrar_nada_quando_o_estado_nao_muda(ConnectionStatus antes, ConnectionStatus provedorDiz) {
        // prova: idempotente, e fora do diagrama não é exceção que vá à DLQ · mata: trilha e evento a cada aviso;
        // PENDING do provedor desfazendo ACTIVE
        local = antes;
        provedor = () -> new ConnectionState(provedorDiz, PRAZO);

        processar();

        assertThat(trilha).isEmpty();
        assertThat(publicados).isEmpty();
        assertThat(passos).filteredOn(p -> p.contains("update")).allMatch(p -> p.endsWith("update " + antes));
        assertThat(situacao).isEqualTo(WebhookStatus.PROCESSED);
    }

    @Test
    void deve_ler_a_recusa_de_consentimento_como_estado() {
        // prova: os dois erros tipados da porta são transição, não falha · mata: retry e DLQ no consentimento retirado
        provedor = () -> {
            throw new ConsentRevokedException();
        };
        processar();
        assertThat(passos).contains("1:update REVOKED", "1:finish PROCESSED");

        passos.clear();
        situacao = WebhookStatus.RECEIVED;
        provedor = () -> {
            throw new ConsentExpiredException();
        };
        processar();
        assertThat(passos).contains("2:update EXPIRED", "2:finish PROCESSED");
    }

    @Test
    void deve_tentar_de_novo_quando_outra_transicao_passou_na_frente() {
        // prova: a gravação é condicional ao estado lido antes da consulta · mata: gravar por cima; trilha da transição
        // que não aconteceu
        ninguemMexeu = false;
        local = ConnectionStatus.EXPIRED;

        assertThatThrownBy(this::processar).isInstanceOf(RuntimeException.class)
                .isNotInstanceOf(PermanentMessageException.class);

        assertThat(trilha).isEmpty();
        assertThat(publicados).isEmpty();
        assertThat(situacao).isNotEqualTo(WebhookStatus.PROCESSED);
    }

    @Test
    void deve_repetir_o_provedor_fora_e_marcar_failed_so_na_quinta() {
        // prova: a falha sobe para o retry, com a classe gravada e sem o texto · mata: engolir; FAILED na primeira;
        // mensagem da exceção em last_error
        provedor = () -> {
            throw new ProviderUnavailableException();
        };

        for (int i = 1; i <= 5; i++) {
            assertThatThrownBy(this::processar).isInstanceOf(ProviderUnavailableException.class);
            assertThat(situacao).as("tentativa %d", i)
                    .isEqualTo(i < 5 ? WebhookStatus.PUBLISHED : WebhookStatus.FAILED);
            assertThat(erro).isEqualTo(ProviderUnavailableException.class.getName());
        }
    }

    @Test
    void deve_mandar_direto_a_dlq_a_resposta_invalida() {
        // prova: repetir não resolve · mata: 5 tentativas para payload inválido
        provedor = () -> {
            throw new InvalidPayloadException();
        };

        assertThatThrownBy(this::processar).isInstanceOf(PermanentMessageException.class);

        assertThat(situacao).isEqualTo(WebhookStatus.FAILED);
    }

    @Test
    void deve_esperar_quatro_vezes_e_ignorar_na_quinta_a_conexao_desconhecida() {
        // prova: 5 tentativas e IGNORED, sem DLQ · mata: IGNORED na primeira; lançar na quinta; contar em memória
        conhecida = false;

        for (int i = 1; i <= 4; i++) {
            assertThatThrownBy(this::processar).isNotInstanceOf(PermanentMessageException.class)
                    .isInstanceOf(RuntimeException.class);
            assertThat(situacao).isEqualTo(WebhookStatus.PUBLISHED);
        }
        processar();

        assertThat(situacao).isEqualTo(WebhookStatus.IGNORED);
        assertThat(publicados).isEmpty();
    }

    @Test
    void deve_ignorar_ja_na_volta_o_que_passou_da_quinta() {
        // prova: mensagem devolvida à fila depois de contada a quinta (M-0061) não vai à DLQ · mata: «== 5»
        conhecida = false;
        tentativas = 5;

        processar();

        assertThat(situacao).isEqualTo(WebhookStatus.IGNORED);
    }

    @ParameterizedTest
    @EnumSource(value = WebhookStatus.class, names = {"PROCESSED", "IGNORED"})
    void deve_descartar_a_entrega_repetida(WebhookStatus jaEncerrado) {
        // prova: at-least-once · mata: processar duas vezes
        situacao = jaEncerrado;

        processar();

        assertThat(passos).isEmpty();
        assertThat(consultas).isZero();
    }

    @Test
    void deve_reprocessar_o_que_falhou_e_aceitar_o_evento_que_o_expurgo_ja_levou() {
        // prova: FAILED volta pelo replay (M-0070) e evento apagado não é erro · mata: descartar FAILED; estourar no
        // evento ausente
        situacao = WebhookStatus.FAILED;
        processar();
        assertThat(situacao).isEqualTo(WebhookStatus.PROCESSED);

        passos.clear();
        existeEvento = false;
        processar();
        assertThat(passos).isEmpty();
    }

    @Test
    void deve_deixar_a_referencia_do_provedor_fora_do_texto_do_aviso_pendente() {
        // prova: nada dos ids do provedor em toString · mata: o toString padrão do record
        assertThat(new WebhookStore.Pending("test-provedor", tipo, "test-ref", situacao, 1).toString())
                .doesNotContain("test-ref");
    }

    @Test
    void deve_apagar_o_que_chegou_ha_mais_de_90_dias() {
        // prova: D8 · mata: outro prazo; corte pelo relógio do banco
        Instant corte = relogio.instant().minus(Duration.ofDays(90)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

        assertThat(servico().purge()).isEqualTo(7);

        assertThat(passos).containsExactly("apagar antes de " + corte);
    }
}
