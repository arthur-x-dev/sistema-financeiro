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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0061: já há uma fila com o nome e outros argumentos. A aplicação não a apaga, e diz qual é. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@ExtendWith(OutputCaptureExtension.class)
@Tag("mensageria")
class TopologiaDivergenteIT {

    private static final String FILA = "integrations.sync-requested";

    private static RabbitDeTeste rabbit;

    @DynamicPropertySource
    static void comFilaAntiga(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        rabbit = RabbitDeTeste.vhostNovo();
        rabbit.registrar(registro);
        rabbit.comCanal(canal -> canal.queueDeclare(FILA, true, false, false, null));
        rabbit.publicar("", FILA, "test-antiga", Map.of(), "{}");
    }

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    PlatformTransactionManager transacoes;

    @Test
    void deve_manter_a_fila_divergente_e_avisar_no_log(CapturedOutput saida) {
        // prova: diferença com o que existe não destrói mensagem e é visível · mata: apagar e recriar; engolir o erro
        new TransactionTemplate(transacoes).executeWithoutResult(s -> outbox.append(
                new OutboxEvent("Teste", UUID.randomUUID(), FILA, Map.of())));

        relay.publishPending();

        assertThat(saida).contains("PRECONDITION_FAILED").contains(FILA);
        assertThat(rabbit.fila(FILA).get("arguments")).isEqualTo(Map.of());
        assertThat(rabbit.esperar(FILA, 1, Duration.ofSeconds(10)).getFirst().getProps().getMessageId())
                .isEqualTo("test-antiga");
    }
}
