package com.fintrack.shared.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.outbox.OutboxEvent;
import com.fintrack.shared.outbox.OutboxRelay;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import com.rabbitmq.client.GetResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * M-0061, o que todo consumidor ganha da fábrica padrão do {@code @RabbitListener}: 5 tentativas com espera, DLQ,
 * erro definitivo direto, correlação no MDC e log sem corpo nem mensagem de exceção. O consumidor é do teste: a ficha
 * não entrega nenhum.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import({RelogioDeTeste.class, RetryEDlqIT.ComConsumidor.class})
@ExtendWith(OutputCaptureExtension.class)
@Tag("mensageria")
class RetryEDlqIT {

    private static final String FILA = "integrations.sync-requested";
    private static final Duration ATE = Duration.ofSeconds(45);

    private static RabbitDeTeste rabbit;

    @DynamicPropertySource
    static void isolado(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        rabbit = RabbitDeTeste.vhostNovo();
        rabbit.registrar(registro);
    }

    @Autowired
    Consumidor consumidor;

    @Autowired
    ConfigurableApplicationContext contexto;

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    PlatformTransactionManager transacoes;

    @Test
    void deve_tentar_5_vezes_com_espera_crescente_e_mandar_a_dlq() {
        // prova: 5 ao todo, 1-2-4-8 s, e nada se perde · mata: 3 ou 6 tentativas; sem espera; espera fixa; descartar
        // ou devolver à fila depois de esgotar
        String id = enviar(n -> {
            throw new IllegalStateException("test-sempre-falha");
        });

        GetResponse morta = naDlq(id);

        List<Long> instantes = consumidor.tentativas(id);
        assertThat(instantes).hasSize(5);
        for (int i = 1; i < 5; i++) {
            long nominal = 1000L << (i - 1);
            assertThat((instantes.get(i) - instantes.get(i - 1)) / 1_000_000).as("espera %d", i)
                    .isBetween(nominal * 7 / 10, nominal * 13 / 10 + 1000);
        }
        assertThat(new String(morta.getBody(), StandardCharsets.UTF_8)).isEqualTo(corpo(id));
    }

    @Test
    void deve_mandar_direto_a_dlq_o_erro_definitivo() {
        // prova: repetir não adianta · mata: erro definitivo tratado como os outros
        String id = enviar(n -> {
            throw new PermanentMessageException("test-definitivo");
        });

        naDlq(id);

        assertThat(consumidor.tentativas(id)).hasSize(1);
    }

    @Test
    void deve_parar_de_repetir_quando_passa() {
        // prova: falha passageira não vai à DLQ · mata: mandar à DLQ na primeira falha
        String id = enviar(n -> {
            if (n < 3) {
                throw new IllegalStateException("test-passageira");
            }
        });

        Awaitility.await().atMost(ATE).untilAsserted(() -> assertThat(consumidor.concluidas).contains(id));

        assertThat(consumidor.tentativas(id)).hasSize(3);
        assertThat(rabbit.esvaziar(FILA + ".dlq")).extracting(m -> m.getProps().getMessageId()).doesNotContain(id);
    }

    @Test
    void deve_guardar_a_mensagem_e_seguir_consumindo_depois_de_um_Error() {
        // prova: `Error` não some com a mensagem nem mata o consumidor · mata: só `Exception` vai à DLQ; contêiner
        // que para no `Error`
        String ruim = enviar(n -> {
            throw new StackOverflowError("test-estouro");
        });

        naDlq(ruim);
        assertThat(consumidor.tentativas(ruim).size()).isBetween(1, 5);
        String boa = enviar(n -> { });
        Awaitility.await().atMost(ATE).untilAsserted(() -> assertThat(consumidor.concluidas).contains(boa));
    }

    @Test
    void deve_nao_escrever_o_corpo_nem_a_mensagem_da_excecao_no_log(CapturedOutput saida) {
        // prova: regra 5 da fase · mata: o WARN padrão do Spring AMQP, que imprime a mensagem e a pilha com o texto
        String id = enviar(n -> {
            throw new IllegalStateException("test-segredo-da-excecao");
        }, "test-segredo-do-corpo");

        naDlq(id);

        assertThat(saida).contains(id).doesNotContain("test-segredo-da-excecao").doesNotContain("test-segredo-do-corpo");
    }

    @Test
    void deve_levar_o_correlation_id_da_gravacao_ate_o_mdc_do_consumidor() {
        // prova: B15, de quem gravou ao consumidor · mata: cabeçalho não lido; MDC preenchido com um novo
        String correlacao = UUID.randomUUID().toString();
        MDC.put("correlationId", correlacao);
        String id;
        try {
            id = new TransactionTemplate(transacoes).execute(s -> outbox.append(
                    new OutboxEvent("Teste", UUID.randomUUID(), FILA, Map.of()))).toString();
        } finally {
            MDC.remove("correlationId");
        }

        relay.publishPending();

        Awaitility.await().atMost(ATE).untilAsserted(() -> assertThat(consumidor.concluidas).contains(id));
        assertThat(consumidor.correlacoes.get(id)).isEqualTo(correlacao);
    }

    @Test
    void deve_gerar_correlacao_nova_quando_o_cabecalho_falta_ou_nao_e_uuid() {
        // prova: nada de texto de fora no log, nem a correlação da mensagem anterior · mata: MDC sem limpar; usar o
        // cabeçalho como veio
        String anterior = UUID.randomUUID().toString();
        String primeira = enviarCom(Map.of("X-Correlation-Id", anterior));
        String semCabecalho = enviarCom(Map.of());
        String forjada = enviarCom(Map.of("X-Correlation-Id", "x\ninjetado"));

        Awaitility.await().atMost(ATE).untilAsserted(() -> assertThat(consumidor.concluidas)
                .contains(primeira, semCabecalho, forjada));

        assertThat(consumidor.correlacoes.get(primeira)).isEqualTo(anterior);
        for (String id : List.of(semCabecalho, forjada)) {
            assertThat(consumidor.correlacoes.get(id)).isNotEqualTo(anterior)
                    .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        }
    }

    @Test
    void deve_nao_escrever_no_log_o_message_id_que_nao_e_uuid(CapturedOutput saida) {
        // prova: nada de texto de fora no log · mata: recuperador que imprime o `messageId` como veio
        String forjado = "test-segredo-do-id";
        consumidor.comportamentos.put(forjado, n -> {
            throw new PermanentMessageException("test-definitivo");
        });
        rabbit.publicar("fintrack.integrations", FILA, forjado, Map.of(), "{}");

        naDlq(forjado);

        assertThat(saida).contains("mensagem recusada para a dlq: id=-").doesNotContain(forjado);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void deve_devolver_a_fila_a_mensagem_interrompida_pelo_desligamento(CapturedOutput saida) {
        // prova: a 5.ª tentativa não foi gasta e a falha não é da mensagem, então o deploy não cria morta · mata:
        // recuperador que manda à DLQ a espera interrompida
        String id = enviar(n -> {
            throw new IllegalStateException("test-sempre-falha");
        });
        Awaitility.await().atMost(ATE).pollInterval(Duration.ofMillis(100))
                .until(() -> consumidor.tentativas(id).size() >= 2);

        // `stop`, e não `close`: é a mesma parada dos consumidores, e o framework de teste religa o contexto depois
        contexto.stop();

        assertThat(consumidor.tentativas(id)).hasSizeLessThan(5);
        assertThat(rabbit.esvaziar(FILA + ".dlq")).extracting(m -> m.getProps().getMessageId()).doesNotContain(id);
        assertThat(rabbit.esperar(FILA, 1, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly(id);
        // A fila pode salvar por corrida (o canal fecha antes da recusa); o registro diz o que foi decidido.
        assertThat(saida).contains("devolvida a fila: id=" + id).doesNotContain("recusada para a dlq: id=" + id);
    }

    @Test
    void deve_gastar_as_5_tentativas_do_consumidor_que_se_interrompe() {
        // prova: `interrupt()` do próprio consumidor, com o contêiner ativo, não é parada · mata: flag que fica na
        // thread, derruba a espera e devolve a mensagem sem fim
        String id = enviar(n -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test-interrompe-a-si");
        });

        naDlq(id);

        assertThat(consumidor.tentativas(id)).hasSize(5);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void deve_devolver_a_fila_a_quinta_tentativa_que_a_parada_interrompe(CapturedOutput saida) {
        // prova: a última tentativa cortada no meio não foi gasta · mata: olhar só a interrupção na espera
        var nuncaAbre = new CountDownLatch(1);
        String id = enviar(n -> {
            if (n == 5) {
                try {
                    nuncaAbre.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IllegalStateException("test-cortada", e);
                }
            }
            throw new IllegalStateException("test-sempre-falha");
        });
        Awaitility.await().atMost(ATE).pollInterval(Duration.ofMillis(100))
                .until(() -> consumidor.tentativas(id).size() == 5);

        contexto.stop();

        assertThat(rabbit.esvaziar(FILA + ".dlq")).extracting(m -> m.getProps().getMessageId()).doesNotContain(id);
        assertThat(rabbit.esperar(FILA, 1, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly(id);
        // A fila pode salvar por corrida (o canal fecha antes da recusa); o registro diz o que foi decidido.
        assertThat(saida).contains("devolvida a fila: id=" + id).doesNotContain("recusada para a dlq: id=" + id);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void deve_mandar_a_dlq_a_quinta_tentativa_que_falha_de_verdade_durante_a_parada() {
        // prova: esgotou sem ser interrompida, mesmo parando · mata: devolver à fila tudo o que falha na parada
        var parando = new CountDownLatch(1);
        String id = enviar(n -> {
            if (n == 5) {
                try {
                    // A falha vem dentro dos 5 s que a parada espera antes de interromper.
                    parando.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new AssertionError("test-interrompida-cedo-demais", e);
                }
            }
            throw new IllegalStateException("test-sempre-falha");
        });
        Awaitility.await().atMost(ATE).pollInterval(Duration.ofMillis(100))
                .until(() -> consumidor.tentativas(id).size() == 5);

        contexto.stop();

        naDlq(id);
        assertThat(rabbit.esvaziar(FILA)).extracting(m -> m.getProps().getMessageId()).doesNotContain(id);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void deve_devolver_a_fila_a_quinta_tentativa_cortada_por_quem_engole_a_interrupcao(CapturedOutput saida) {
        // prova: M-0068 (nota da M-0061): o conector engole a InterruptedException, deixa a flag e lança erro sem causa
        // · mata: decidir a devolução só pela cadeia de causas
        var nuncaAbre = new CountDownLatch(1);
        String id = enviar(n -> {
            if (n == 5) {
                try {
                    nuncaAbre.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            throw new IllegalStateException("test-sem-causa");
        });
        Awaitility.await().atMost(ATE).pollInterval(Duration.ofMillis(100))
                .until(() -> consumidor.tentativas(id).size() == 5);

        contexto.stop();

        assertThat(rabbit.esvaziar(FILA + ".dlq")).extracting(m -> m.getProps().getMessageId()).doesNotContain(id);
        assertThat(rabbit.esperar(FILA, 1, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly(id);
        assertThat(saida).contains("devolvida a fila: id=" + id).doesNotContain("recusada para a dlq: id=" + id);
    }

    private String enviar(Comportamento comportamento) {
        return enviar(comportamento, "test");
    }

    private String enviar(Comportamento comportamento, String marca) {
        String id = UUID.randomUUID().toString();
        consumidor.comportamentos.put(id, comportamento);
        consumidor.corpos.put(id, "{\"marca\":\"" + marca + "\"}");
        rabbit.publicar("fintrack.integrations", FILA, id, Map.of(), corpo(id));
        return id;
    }

    private String enviarCom(Map<String, Object> cabecalhos) {
        String id = UUID.randomUUID().toString();
        rabbit.publicar("fintrack.integrations", FILA, id, cabecalhos, "{}");
        return id;
    }

    private String corpo(String id) {
        return consumidor.corpos.get(id);
    }

    /** A mensagem {@code id} na DLQ; as dos outros casos, que o esvaziamento tirar junto, não voltam. */
    private GetResponse naDlq(String id) {
        List<GetResponse> achadas = new ArrayList<>();
        Awaitility.await().atMost(ATE).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            rabbit.esvaziar(FILA + ".dlq").stream().filter(m -> id.equals(m.getProps().getMessageId()))
                    .forEach(achadas::add);
            assertThat(achadas).hasSize(1);
        });
        return achadas.getFirst();
    }

    interface Comportamento {
        void rodar(int tentativa);
    }

    static class Consumidor {

        final Map<String, Comportamento> comportamentos = new ConcurrentHashMap<>();
        final Map<String, String> corpos = new ConcurrentHashMap<>();
        final Map<String, String> correlacoes = new ConcurrentHashMap<>();
        final List<String> concluidas = new CopyOnWriteArrayList<>();
        private final Map<String, List<Long>> tentativas = new ConcurrentHashMap<>();

        List<Long> tentativas(String id) {
            return List.copyOf(tentativas.getOrDefault(id, List.of()));
        }

        @RabbitListener(queues = FILA)
        void receber(Message mensagem) {
            String id = mensagem.getMessageProperties().getMessageId();
            List<Long> vezes = tentativas.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>());
            vezes.add(System.nanoTime());
            correlacoes.put(id, String.valueOf(MDC.get("correlationId")));
            comportamentos.getOrDefault(id, n -> { }).rodar(vezes.size());
            concluidas.add(id);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ComConsumidor {

        @Bean
        Consumidor consumidorDeTeste() {
            return new Consumidor();
        }
    }
}
