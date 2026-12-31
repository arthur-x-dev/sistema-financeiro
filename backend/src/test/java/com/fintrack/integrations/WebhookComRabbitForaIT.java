package com.fintrack.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitAtrasDoProxy;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0068, B10: com o broker fora o webhook aceita, e o aviso chega ao consumidor quando ele volta. O relay roda na
 * agenda. «Até a transação aparecer» fica para a última entre esta ficha e a M-0067.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.outbox.cron=* * * * * *"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
@Tag("resiliencia")
class WebhookComRabbitForaIT extends ComAgregador {

    /** Um vhost só desta classe: os consumidores dos outros contextos do mesmo broker não levam a mensagem. */
    private static final String VHOST = "webhook-" + UUID.randomUUID();

    @DynamicPropertySource
    static void brokerAtrasDoProxy(DynamicPropertyRegistry registro) {
        rabbitmqctl("add_vhost", VHOST);
        rabbitmqctl("set_permissions", "-p", VHOST, RabbitAtrasDoProxy.broker().getAdminUsername(), ".*", ".*", ".*");
        registro.add("spring.rabbitmq.virtual-host", () -> VHOST);
        BancoProprio.registrar(registro);
        registro.add("spring.rabbitmq.host", RabbitAtrasDoProxy::host);
        registro.add("spring.rabbitmq.port", RabbitAtrasDoProxy::porta);
        registro.add("spring.rabbitmq.username", () -> RabbitAtrasDoProxy.broker().getAdminUsername());
        registro.add("spring.rabbitmq.password", () -> RabbitAtrasDoProxy.broker().getAdminPassword());
    }

    private static void rabbitmqctl(String... argumentos) {
        try {
            var r = RabbitAtrasDoProxy.broker().execInContainer(
                    Stream.concat(Stream.of("rabbitmqctl"), Stream.of(argumentos)).toArray(String[]::new));
            if (r.getExitCode() != 0) {
                throw new IllegalStateException("rabbitmqctl: " + r.getStderr());
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Value("${local.server.port}")
    int porta;

    @Value("${FINTRACK_WEBHOOK_SECRET_SIMULADO}")
    String segredo;

    @Test
    void deve_aceitar_com_o_broker_fora_e_processar_quando_ele_volta() {
        // prova: nada é publicado no pedido, e o consumidor se religa · mata: publicar na requisição; 503 com o broker
        // fora; consumidor que morre na primeira queda
        String evento = Webhooks.idDeEvento();
        byte[] corpo = Webhooks.corpo(evento, "connection.changed", "sim-test-" + evento, relogio.instant());
        RabbitAtrasDoProxy.derrubar();
        try (Webhooks provedor = new Webhooks(porta, segredo)) {
            assertThat(provedor.assinado(corpo, relogio.instant()).statusCode()).isEqualTo(202);
            assertThat(status(evento)).isEqualTo("RECEIVED");
        } finally {
            RabbitAtrasDoProxy.devolver();
        }

        Awaitility.await().atMost(Duration.ofSeconds(90))
                .untilAsserted(() -> assertThat(status(evento)).isEqualTo("IGNORED"));
    }

    private String status(String evento) {
        return jdbc.queryForObject("select status from webhook_events where external_event_id = ?", String.class,
                evento);
    }
}
