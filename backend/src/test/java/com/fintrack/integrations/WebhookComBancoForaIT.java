package com.fintrack.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.PostgresAtrasDoProxy;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import java.net.http.HttpResponse;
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

/** M-0068, B10: com o Postgres fora o provedor ouve 503 e reenvia. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "spring.datasource.hikari.connection-timeout=2000"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
@Tag("resiliencia")
class WebhookComBancoForaIT extends ComAgregador {

    @DynamicPropertySource
    static void bancoAtrasDoProxy(DynamicPropertyRegistry registro) {
        Containers.propriedadesDeConexao().forEach((nome, valor) -> {
            if (!nome.startsWith("spring.datasource.")) {
                registro.add(nome, () -> valor);
            }
        });
        registro.add("spring.datasource.url", PostgresAtrasDoProxy::url);
        registro.add("spring.datasource.username", PostgresAtrasDoProxy::usuario);
        registro.add("spring.datasource.password", PostgresAtrasDoProxy::senha);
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
    void deve_responder_503_sem_guardar_nada_e_aceitar_o_reenvio() {
        // prova: passo «banco fora» · mata: 500; 202 antes do commit; lembrança em memória que faz do reenvio um 200
        String evento = Webhooks.idDeEvento();
        byte[] corpo = Webhooks.corpo(evento, "transactions.available", "sim-test-" + evento, relogio.instant());
        try (Webhooks provedor = new Webhooks(porta, segredo)) {
            HttpResponse<String> fora;
            PostgresAtrasDoProxy.derrubar();
            try {
                fora = provedor.assinado(corpo, relogio.instant());
            } finally {
                PostgresAtrasDoProxy.devolver();
            }
            assertThat(fora.statusCode()).as(fora.body()).isEqualTo(503);
            assertThat(fora.body()).contains("urn:fintrack:problem:provider-unavailable");
            Awaitility.await().ignoreExceptions()
                    .until(() -> jdbc.queryForObject("select 1", Integer.class) == 1);
            assertThat(jdbc.queryForList("select id from webhook_events where external_event_id = ?", evento))
                    .isEmpty();

            assertThat(provedor.assinado(corpo, relogio.instant()).statusCode()).isEqualTo(202);
        }
    }

    @Test
    void deve_responder_503_quando_a_conexao_cai_no_meio_da_gravacao() {
        // prova: passo «banco fora» com a queda depois do begin, quando o rollback também falha e a exceção dele toma o
        // lugar da do insert · mata: reconhecer a queda só pela exceção do insert ou do begin (500)
        String evento = "test-cortado-" + UUID.randomUUID();
        byte[] corpo = Webhooks.corpo(evento, "transactions.available", "sim-test-corte", relogio.instant());
        jdbc.execute("create function test_corta_a_conexao() returns trigger language plpgsql as "
                + "'begin perform pg_terminate_backend(pg_backend_pid()); return new; end'");
        try (Webhooks provedor = new Webhooks(porta, segredo)) {
            HttpResponse<String> cortado;
            jdbc.execute("create trigger test_corta_a_conexao before insert on webhook_events for each row "
                    + "when (new.external_event_id like 'test-cortado-%') execute function test_corta_a_conexao()");
            try {
                cortado = provedor.assinado(corpo, relogio.instant());
            } finally {
                jdbc.execute("drop trigger test_corta_a_conexao on webhook_events");
            }
            assertThat(cortado.statusCode()).as(cortado.body()).isEqualTo(503);
            assertThat(jdbc.queryForList("select id from webhook_events where external_event_id = ?", evento))
                    .isEmpty();

            assertThat(provedor.assinado(corpo, relogio.instant()).statusCode()).isEqualTo(202);
        } finally {
            jdbc.execute("drop function test_corta_a_conexao()");
        }
    }
}
