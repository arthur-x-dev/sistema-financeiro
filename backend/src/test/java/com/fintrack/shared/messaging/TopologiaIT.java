package com.fintrack.shared.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.outbox.OutboxRelay;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0061, a topologia do ADR-0001 (seção 5 e nota de 2026-12-30), num vhost novo, declarada pela aplicação. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            // M-0068: a webhook-received ganha consumidor, e aqui as mensagens são lidas pelo teste
            "spring.rabbitmq.listener.simple.auto-startup=false"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("mensageria")
class TopologiaIT {

    private static final String[] FILAS = {
        "integrations.webhook-received", "integrations.sync-requested", "integrations.import-requested"};

    private static RabbitDeTeste rabbit;

    @DynamicPropertySource
    static void isolado(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        rabbit = RabbitDeTeste.vhostNovo();
        rabbit.registrar(registro);
    }

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    PlatformTransactionManager transacoes;

    @Autowired
    RabbitAdmin admin;

    /** A primeira publicação abre a conexão; a topologia tem de estar lá antes de a mensagem sair. */
    @BeforeEach
    void publicarUma() {
        new TransactionTemplate(transacoes).executeWithoutResult(s -> outbox.append(
                new OutboxEvent("Teste", UUID.randomUUID(), "integrations.sync-requested", Map.of())));
        relay.publishPending();
        rabbit.esperar("integrations.sync-requested", 1, Duration.ofSeconds(10));
    }

    @ParameterizedTest
    @ValueSource(strings = {"fintrack.integrations", "fintrack.events"})
    void deve_ter_as_exchanges_topic_e_duraveis(String nome) {
        // prova: nomes e tipo do ADR · mata: exchange direct, transitória ou com outro nome
        assertThat(rabbit.exchange(nome)).containsEntry("type", "topic").containsEntry("durable", true)
                .containsEntry("auto_delete", false);
    }

    @Test
    void deve_ter_a_dlx_duravel() {
        // prova: a DLX do ADR · mata: DLX ausente ou que some no restart
        assertThat(rabbit.exchange("fintrack.integrations.dlx")).containsEntry("durable", true)
                .containsEntry("auto_delete", false);
    }

    @Test
    void deve_ter_as_tres_filas_e_as_tres_dlq_e_nenhuma_outra() {
        // prova: os nomes exatos · mata: fila a menos (import-requested, da nota de 2026-12-30), sufixo trocado
        assertThat(rabbit.filas()).containsExactlyInAnyOrder(
                "integrations.webhook-received", "integrations.sync-requested", "integrations.import-requested",
                "integrations.webhook-received.dlq", "integrations.sync-requested.dlq",
                "integrations.import-requested.dlq");
    }

    @ParameterizedTest
    @ValueSource(strings = {"integrations.webhook-received", "integrations.sync-requested",
        "integrations.import-requested"})
    @SuppressWarnings("unchecked")
    void deve_ligar_a_fila_duravel_a_exchange_e_a_dlx(String fila) {
        // prova: durável, ligada pelo próprio nome, morta vai à DLX; a DLQ não expira nem descarta · mata: fila
        // transitória ou auto-delete; sem `x-dead-letter-exchange`; TTL ou teto que joga mensagem fora
        Map<String, Object> principal = rabbit.fila(fila);
        assertThat(principal).containsEntry("durable", true).containsEntry("auto_delete", false)
                .containsEntry("exclusive", false);
        assertThat((Map<String, Object>) principal.get("arguments"))
                .containsEntry("x-dead-letter-exchange", "fintrack.integrations.dlx")
                .doesNotContainKeys("x-message-ttl", "x-max-length", "x-expires");
        assertThat(rabbit.ligacoes(fila)).containsExactly("fintrack.integrations -> " + fila);

        Map<String, Object> morta = rabbit.fila(fila + ".dlq");
        assertThat(morta).containsEntry("durable", true).containsEntry("auto_delete", false);
        assertThat((Map<String, Object>) morta.get("arguments"))
                .doesNotContainKeys("x-message-ttl", "x-max-length", "x-expires", "x-dead-letter-exchange");
    }

    @Test
    void deve_cair_na_dlq_certa_a_mensagem_recusada_de_cada_fila() {
        // prova: o caminho morto funciona, fila a fila · mata: DLQ sem ligação ou ligada à fila errada
        for (String fila : FILAS) {
            rabbit.esvaziar(fila);
            String id = UUID.randomUUID().toString();
            rabbit.publicar("fintrack.integrations", fila, id, Map.of(), "{}");
            rabbit.comCanal(canal -> {
                canal.basicReject(canal.basicGet(fila, false).getEnvelope().getDeliveryTag(), false);
                return null;
            });

            assertThat(rabbit.esperar(fila + ".dlq", 1, Duration.ofSeconds(10)))
                    .extracting(m -> m.getProps().getMessageId()).containsExactly(id);
        }
    }

    @Test
    void deve_aceitar_declarar_de_novo_sem_perder_mensagem() {
        // prova: declaração idempotente, como a de uma segunda instância ou de um restart · mata: apagar e recriar
        rabbit.publicar("fintrack.integrations", "integrations.webhook-received", "test-fica", Map.of(), "{}");

        admin.initialize();
        admin.initialize();

        assertThat(rabbit.esperar("integrations.webhook-received", 1, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly("test-fica");
        assertThat(rabbit.filas()).containsAll(List.of(FILAS));
    }
}
