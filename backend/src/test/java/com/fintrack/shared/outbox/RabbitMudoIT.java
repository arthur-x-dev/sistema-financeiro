package com.fintrack.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitAtrasDoProxy;
import com.fintrack.testsupport.RelogioDeTeste;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
 * M-0061, o broker que aceita e não confirma: a conexão está aberta e a resposta não volta. A rodada não pode custar o
 * prazo de cada linha, com a transação e as linhas presas. O job fica desligado: o caso chama o relay.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
@Tag("resiliencia")
class RabbitMudoIT {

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
    OutboxRelay relay;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transacoes;

    @Test
    void deve_encerrar_a_rodada_sem_esperar_o_prazo_de_cada_linha_quando_o_broker_emudece() throws Exception {
        // prova: com a conexão aberta, três prazos e acabou; confirmação perdida publica de novo · mata: esperar sem
        // prazo; um prazo por linha (10 linhas passam de 50 s); marcar sem confirmação
        gravar();
        assertThat(relay.publishPending()).as("conexão aberta antes de emudecer").isEqualTo(1);
        for (int i = 0; i < 10; i++) {
            gravar();
        }
        RabbitAtrasDoProxy.pendurar();
        try {
            assertThat(CompletableFuture.supplyAsync(relay::publishPending).get(35, TimeUnit.SECONDS)).isZero();
            assertThat(pendentes()).isEqualTo(10);
        } finally {
            RabbitAtrasDoProxy.devolver();
        }

        Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).until(() -> {
            relay.publishPending();
            return pendentes() == 0;
        });
    }

    private void gravar() {
        new TransactionTemplate(transacoes).executeWithoutResult(s -> outbox.append(
                new OutboxEvent("Teste", UUID.randomUUID(), "integrations.sync-requested", Map.of())));
    }

    private int pendentes() {
        return jdbc.queryForObject("select count(*) from outbox_events where published_at is null", Integer.class);
    }
}
