package com.fintrack.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.TestClock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0068: o mesmo aviso, vinte vezes ao mesmo tempo. */
@E2ETest
@Tag("concorrencia")
class WebhookConcorrenteIT extends ComAgregador {

    private static final int IGUAIS = 20;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Value("${local.server.port}")
    int porta;

    @Value("${FINTRACK_WEBHOOK_SECRET_SIMULADO}")
    String segredo;

    @Test
    void deve_gravar_um_evento_e_uma_publicacao_quando_20_iguais_chegam_juntos() throws Exception {
        // prova: o índice único decide, na transação do outbox · mata: «consulta e depois insere»; violação do único
        // como 500; outbox gravado por quem perdeu ou fora da transação do evento
        String evento = Webhooks.idDeEvento();
        Instant agora = relogio.instant();
        byte[] corpo = Webhooks.corpo(evento, "connection.changed", "sim-test-" + evento, agora);
        CountDownLatch largada = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(IGUAIS);
        List<Integer> status = new ArrayList<>();
        try (Webhooks provedor = new Webhooks(porta, segredo)) {
            List<Future<Integer>> pedidos = new ArrayList<>();
            for (int i = 0; i < IGUAIS; i++) {
                pedidos.add(pool.submit(() -> {
                    largada.await();
                    return provedor.assinado(corpo, agora).statusCode();
                }));
            }
            largada.countDown();
            for (Future<Integer> pedido : pedidos) {
                status.add(pedido.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(status).containsOnly(202, 200).filteredOn(s -> s == 202).hasSize(1);
        assertThat(jdbc.queryForList("select id from webhook_events where external_event_id = ?", evento)).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id in "
                + "(select id from webhook_events where external_event_id = ?)", Integer.class, evento)).isEqualTo(1);
    }
}
