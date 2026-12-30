package com.fintrack.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitAtrasDoProxy;
import com.fintrack.testsupport.RabbitDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * M-0061, B10: broker fora, gravar funciona; de volta, a mensagem chega sem ação de ninguém. Aqui o job roda de
 * verdade, na agenda, com o ShedLock.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.outbox.cron=* * * * * *"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
@Tag("resiliencia")
class RabbitForaIT {

    private static final String FILA = "integrations.sync-requested";

    @DynamicPropertySource
    static void brokerAtrasDoProxy(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        registro.add("spring.rabbitmq.host", RabbitAtrasDoProxy::host);
        registro.add("spring.rabbitmq.port", RabbitAtrasDoProxy::porta);
        registro.add("spring.rabbitmq.username", () -> RabbitAtrasDoProxy.broker().getAdminUsername());
        registro.add("spring.rabbitmq.password", () -> RabbitAtrasDoProxy.broker().getAdminPassword());
    }

    @Autowired
    Outbox outbox;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transacoes;

    @Value("${local.management.port}")
    int portaDeGestao;

    @Test
    void deve_gravar_com_o_broker_fora_e_entregar_quando_ele_volta() throws Exception {
        // prova: critério de pronto da ficha · mata: publicar na requisição; marcar sem confirmação; job que morre no
        // primeiro erro de conexão; saúde que derruba a aplicação
        RabbitDeTeste rabbit = RabbitDeTeste.padraoDe(RabbitAtrasDoProxy.broker());
        UUID id;
        RabbitAtrasDoProxy.derrubar();
        try {
            id = new TransactionTemplate(transacoes).execute(s -> outbox.append(
                    new OutboxEvent("Teste", UUID.randomUUID(), FILA, Map.of())));
            Awaitility.await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(8))
                    .until(() -> publicadas() == 0);
            HttpResponse<String> saude = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + portaDeGestao + "/actuator/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(saude.statusCode()).isEqualTo(200);
        } finally {
            RabbitAtrasDoProxy.devolver();
        }

        Awaitility.await().atMost(Duration.ofSeconds(60)).until(() -> publicadas() == 1);
        assertThat(rabbit.esperar(FILA, 1, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).contains(id.toString());
    }

    private int publicadas() {
        return jdbc.queryForObject("select count(*) from outbox_events where published_at is not null", Integer.class);
    }
}
