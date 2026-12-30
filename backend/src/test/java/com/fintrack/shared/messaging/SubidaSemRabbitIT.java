package com.fintrack.shared.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.FintrackApplication;
import com.fintrack.shared.outbox.BrokerUnavailableException;
import com.fintrack.shared.outbox.MessagePublisher;
import com.fintrack.shared.outbox.OutboxMessage;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.outbox.OutboxRelay;
import com.fintrack.shared.outbox.PublicacaoDoOutbox;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0061: a aplicação sobe sem broker, e o perfil {@code openapi}, sem banco e sem broker. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@ExtendWith(OutputCaptureExtension.class)
@Tag("resiliencia")
class SubidaSemRabbitIT {

    @DynamicPropertySource
    static void semBroker(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        registro.add("spring.rabbitmq.port", () -> 1);
    }

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    PlatformTransactionManager transacoes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MessagePublisher publicador;

    @Value("${local.management.port}")
    int portaDeGestao;

    @Test
    void deve_subir_saudavel_e_guardar_o_evento_quando_nao_ha_broker() throws Exception {
        // prova: RabbitMQ fora do health e da partida · mata: `management.health.rabbit` ligado; declaração da
        // topologia que derruba a subida; rodada que lança quando não conecta
        new TransactionTemplate(transacoes).executeWithoutResult(s -> outbox.append(
                new OutboxEvent("Teste", UUID.randomUUID(), "integrations.sync-requested", Map.of())));

        assertThat(relay.publishPending()).isZero();

        HttpResponse<String> saude = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + portaDeGestao + "/actuator/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(saude.statusCode()).isEqualTo(200);
        assertThat(saude.body()).contains("\"UP\"");
    }

    @Test
    void deve_dar_um_so_aviso_por_rodada_com_varios_pendentes_e_o_broker_fora(CapturedOutput saida) {
        // prova: conexão recusada de verdade é «sem broker», e não falha de cada linha · mata: publicador que deixa a
        // exceção de conexão como a de um item; relay que segue para os outros
        jdbc.update("delete from outbox_events");
        for (int i = 0; i < 20; i++) {
            new TransactionTemplate(transacoes).executeWithoutResult(s -> outbox.append(
                    new OutboxEvent("Teste", UUID.randomUUID(), "integrations.sync-requested", Map.of())));
        }

        assertThat(relay.publishPending()).isZero();

        assertThat(saida.getAll().lines().filter(l -> l.contains("WARN") && l.contains("OutboxRelay"))).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where published_at is null", Integer.class))
                .isEqualTo(20);
        OutboxMessage linha = new OutboxMessage(UUID.randomUUID(), "Teste", UUID.randomUUID(),
                "integrations.sync-requested", "{\"version\":1,\"correlationId\":\"test\",\"data\":{}}", Instant.now());
        assertThatThrownBy(() -> publicador.publish(linha)).isInstanceOf(BrokerUnavailableException.class);
    }

    @Test
    void deve_subir_o_perfil_openapi_sem_banco_sem_broker_e_sem_o_job() {
        // prova: `task api:export` segue funcionando · mata: relay ou cofre do outbox criados sem `@Profile`
        try (ConfigurableApplicationContext contexto = new SpringApplicationBuilder(FintrackApplication.class)
                .profiles("openapi").properties("server.port=0").run()) {
            assertThat(contexto.getBeanNamesForType(PublicacaoDoOutbox.class)).isEmpty();
        }
    }
}
