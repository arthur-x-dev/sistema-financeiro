package com.fintrack.integrations.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.application.port.in.ReceiveWebhook.Receipt;
import com.fintrack.integrations.application.port.out.WebhookStore;
import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.WebhookStatus;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidSignatureException;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.TestClock;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0068: receber o aviso: conferir, gravar com o outbox, contar a recusa. */
class WebhookReceptionServiceTest {

    private static final byte[] CORPO = "test-corpo-cru".getBytes(StandardCharsets.UTF_8);
    private static final WebhookHeaders CABECALHOS = new WebhookHeaders(Map.of("X-Signature", List.of("test-a")));
    private static final Instant ASSINADO = Instant.parse("2026-01-15T11:59:58Z");
    private static final VerifiedWebhook AVISO = new VerifiedWebhook("test-evento-1",
            VerifiedWebhook.Type.CONNECTION_CHANGED, "test-ref-1", Instant.parse("2026-01-15T11:59:00Z"), ASSINADO);

    private final TestClock relogio = new TestClock();
    private final SimpleMeterRegistry medidas = new SimpleMeterRegistry();
    private final List<String> passos = new ArrayList<>();
    private final List<OutboxEvent> publicados = new ArrayList<>();
    private final List<UUID> gravados = new ArrayList<>();
    private final List<Instant> instantes = new ArrayList<>();
    private boolean repetido;
    private RuntimeException falhaDoBanco;
    private RuntimeException recusa;
    private int transacao;
    private int transacoes;

    private final WebhookVerifier verificador = new WebhookVerifier() {
        @Override
        public ProviderId provider() {
            return new ProviderId("test-provedor");
        }

        @Override
        public VerifiedWebhook verify(WebhookHeaders headers, byte[] rawBody, Instant now) {
            assertThat(headers).isEqualTo(CABECALHOS);
            assertThat(rawBody).isEqualTo(CORPO);
            instantes.add(now);
            if (recusa != null) {
                throw recusa;
            }
            return AVISO;
        }
    };

    private final WebhookStore store = new WebhookStore() {
        @Override
        public boolean insert(UUID id, String provider, VerifiedWebhook event, Instant receivedAt) {
            if (falhaDoBanco != null) {
                throw falhaDoBanco;
            }
            assertThat(provider).isEqualTo("test-provedor");
            assertThat(event).isEqualTo(AVISO);
            assertThat(receivedAt).isBetween(TestClock.INICIO, TestClock.INICIO.plusSeconds(1));
            passos.add(transacao + ":insert");
            gravados.add(id);
            return !repetido;
        }

        @Override
        public Optional<Pending> startAttempt(UUID id) {
            throw new AssertionError("receber não processa");
        }

        @Override
        public void link(UUID id, UUID connectionId, UUID userId) {
            throw new AssertionError("receber não liga");
        }

        @Override
        public void finish(UUID id, WebhookStatus status, String error) {
            throw new AssertionError("receber não encerra");
        }

        @Override
        public int deleteReceivedBefore(Instant cutoff) {
            throw new AssertionError("receber não apaga");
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

    private WebhookReceptionService servico(Optional<WebhookVerifier> quem) {
        return new WebhookReceptionService(quem, store, evento -> {
            passos.add(transacao + ":outbox");
            publicados.add(evento);
            return UUID.randomUUID();
        }, relogio, transacional, medidas);
    }

    private Receipt receber() {
        return servico(Optional.of(verificador)).receive("test-provedor", CABECALHOS, CORPO);
    }

    @Test
    void deve_so_aceitar_o_provedor_ligado() {
        // prova: passo 1 · mata: comparar sem olhar o id; aceitar sem verificador
        assertThat(servico(Optional.of(verificador)).accepts("test-provedor")).isTrue();
        assertThat(servico(Optional.of(verificador)).accepts("TEST-PROVEDOR")).isFalse();
        assertThat(servico(Optional.of(verificador)).accepts("outro")).isFalse();
        assertThat(servico(Optional.empty()).accepts("test-provedor")).isFalse();
    }

    @Test
    void deve_gravar_o_evento_e_o_outbox_na_mesma_transacao_so_com_o_id() {
        // prova: passo 7 · mata: duas transações; outbox antes do commit do evento; referência ou tipo na mensagem
        assertThat(receber()).isEqualTo(Receipt.ACCEPTED);

        assertThat(passos).containsExactly("1:insert", "1:outbox");
        assertThat(publicados).containsExactly(new OutboxEvent("WebhookEvent", gravados.getFirst(),
                "integrations.webhook-received", Map.of("webhookEventId", gravados.getFirst())));
        assertThat(instantes).singleElement().satisfies(
                t -> assertThat(t).isBetween(TestClock.INICIO, TestClock.INICIO.plusSeconds(1)));
    }

    @Test
    void deve_dizer_que_e_repetido_sem_publicar() {
        // prova: passo 7, id já visto · mata: publicar de novo; repetição como erro
        repetido = true;

        assertThat(receber()).isEqualTo(Receipt.DUPLICATE);

        assertThat(publicados).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"HEADER,cabecalho", "SIGNATURE,assinatura", "WINDOW,janela", ",corpo"})
    void deve_contar_a_recusa_com_o_motivo_e_nada_de_fora_no_rotulo(InvalidSignatureException.Reason motivo,
            String rotulo) {
        // prova: os três motivos de 401 e o corpo ilegível só se distinguem na métrica · mata: um motivo só; rótulo com
        // id de evento, referência ou IP; recusa que grava
        recusa = motivo == null ? new InvalidPayloadException() : new InvalidSignatureException(motivo);

        assertThatThrownBy(this::receber).isSameAs(recusa);

        assertThat(medidas.get("fintrack.webhook.recusas").tag("motivo", rotulo).counter().count()).isEqualTo(1);
        assertThat(medidas.getMeters()).singleElement().satisfies(m -> assertThat(m.getId().getTags())
                .containsExactlyInAnyOrder(Tag.of("provider", "test-provedor"), Tag.of("motivo", rotulo)));
        assertThat(passos).isEmpty();
    }

    @Test
    void deve_responder_indisponivel_quando_o_banco_nao_atende_e_so_entao() {
        // prova: «banco fora» é 503 · mata: 500 na queda; engolir violação ou erro de programa como 503
        // a não classificada é a falha do rollback, que toma o lugar da do insert quando a conexão cai no meio
        for (RuntimeException queda : List.of(new DataAccessResourceFailureException("test-fora"),
                new CannotCreateTransactionException("test-fora"),
                new JpaSystemException(new IllegalStateException("test-rollback")))) {
            falhaDoBanco = queda;
            assertThatThrownBy(this::receber).isInstanceOf(ServicoIndisponivelException.class).hasCause(queda);
        }
        for (RuntimeException defeito : List.of(new IllegalStateException("test-defeito"),
                new DataIntegrityViolationException("test-restricao"),
                new InvalidDataAccessApiUsageException("test-uso"),
                new BadSqlGrammarException("test-tarefa", "test-sql", new SQLException("test-sintaxe")))) {
            falhaDoBanco = defeito;
            assertThatThrownBy(this::receber).isSameAs(defeito);
        }
    }
}
