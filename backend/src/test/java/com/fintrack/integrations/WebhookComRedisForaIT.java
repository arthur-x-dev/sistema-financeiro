package com.fintrack.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RedisAtrasDoProxy;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** M-0068, ADR-0002 M3: com o Redis fora a cota de recusas vale na memória da instância. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
@Tag("resiliencia")
@Tag("seguranca")
class WebhookComRedisForaIT extends ComAgregador {

    @DynamicPropertySource
    static void redisAtrasDoProxy(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        registro.add("spring.data.redis.host", RedisAtrasDoProxy::host);
        registro.add("spring.data.redis.port", RedisAtrasDoProxy::porta);
    }

    @Autowired
    TestClock relogio;

    @Value("${local.server.port}")
    int porta;

    @Value("${FINTRACK_WEBHOOK_SECRET_SIMULADO}")
    String segredo;

    @Test
    void deve_continuar_aceitando_e_barrando_com_o_redis_fora() {
        // prova: nem abre nem vira 500 · mata: cota que deixa tudo passar sem Redis; erro do Redis como 500 ou 503
        String evento = Webhooks.idDeEvento();
        Instant agora = relogio.instant();
        byte[] corpo = Webhooks.corpo(evento, "transactions.available", "sim-test-" + evento, agora);
        RedisAtrasDoProxy.derrubar();
        try (Webhooks provedor = new Webhooks(porta, segredo)) {
            assertThat(provedor.assinado(corpo, agora).statusCode()).isEqualTo(202);
            for (int i = 0; i < 60; i++) {
                assertThat(provedor.enviar(Webhooks.SIMULADO, corpo).statusCode()).as("recusa %d", i).isEqualTo(401);
            }
            assertThat(provedor.enviar(Webhooks.SIMULADO, corpo).statusCode()).isEqualTo(429);
        } finally {
            RedisAtrasDoProxy.devolver();
        }
    }
}
