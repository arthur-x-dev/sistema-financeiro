package com.fintrack.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.Repo;
import com.fintrack.testsupport.TestClock;
import com.rabbitmq.client.GetResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0061, o relay contra Postgres e RabbitMQ reais, num banco e num vhost só dele. O job fica desligado (perfil test):
 * os casos chamam {@link OutboxRelay}, sem o lock do agendador, que é o que deixa provar o {@code SKIP LOCKED}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("mensageria")
class OutboxRelayIT {

    private static final String COMANDO = "integrations.sync-requested";
    private static final UUID CONEXAO = UUID.fromString("01900000-0000-7000-8000-000000000001");

    private static RabbitDeTeste rabbit;
    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void isolado(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
        rabbit = RabbitDeTeste.vhostNovo();
        rabbit.registrar(registro);
    }

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transacoes;

    @Autowired
    TestClock relogio;

    @Autowired
    ThreadPoolTaskScheduler agendador;

    @Autowired
    RabbitAdmin admin;

    @Value("${local.management.port}")
    int portaDeGestao;

    @BeforeEach
    void esvaziar() {
        jdbc.update("delete from outbox_events");
        rabbit.esvaziar(COMANDO);
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_entregar_na_fila_a_linha_gravada_na_transacao_e_marcar_published_at() {
        // prova: o caminho inteiro, com o envelope do contrato · mata: ninguém publica; exchange ou chave errados;
        // messageId novo a cada envio; mensagem não persistente; correlationId só na coluna; campo a mais no corpo
        String correlacao = UUID.randomUUID().toString();
        MDC.put("correlationId", correlacao);
        UUID id;
        try {
            id = gravar(evento(COMANDO));
        } finally {
            MDC.remove("correlationId");
        }

        assertThat(relay.publishPending()).isEqualTo(1);

        GetResponse mensagem = rabbit.esperar(COMANDO, 1, Duration.ofSeconds(10)).getFirst();
        assertThat(mensagem.getEnvelope().getExchange()).isEqualTo("fintrack.integrations");
        assertThat(mensagem.getProps().getMessageId()).isEqualTo(id.toString());
        assertThat(mensagem.getProps().getType()).isEqualTo(COMANDO);
        assertThat(mensagem.getProps().getDeliveryMode()).isEqualTo(2);
        assertThat(mensagem.getProps().getContentType()).isEqualTo("application/json");
        assertThat(String.valueOf(mensagem.getProps().getHeaders().get("X-Correlation-Id"))).isEqualTo(correlacao);

        Map<String, Object> corpo = json(new String(mensagem.getBody(), StandardCharsets.UTF_8));
        Map<String, Object> referencia = json(Repo.ler(Repo.doRepositorio(
                "backend/src/test/resources/contracts/mensagens/envelope.json")));
        Instant ocorrido = Instant.parse((String) corpo.remove("occurredAt"));
        referencia.remove("occurredAt");
        assertThat(corpo).isEqualTo(referencia);
        Map<String, Object> linha = jdbc.queryForMap(
                "select occurred_at, published_at, payload->>'correlationId' as correlacao from outbox_events");
        assertThat(ocorrido).isEqualTo(((Timestamp) linha.get("occurred_at")).toInstant());
        assertThat(linha.get("correlacao")).isEqualTo(correlacao);
        assertThat(linha.get("published_at")).isNotNull();

        assertThat(relay.publishPending()).as("publicada não sai de novo").isZero();
    }

    @Test
    void deve_usar_o_id_da_mensagem_como_correlacao_quando_nao_ha_requisicao() {
        // prova: job sem MDC também grava correlação · mata: nulo; texto «null»
        MDC.remove("correlationId");
        UUID id = gravar(evento(COMANDO));

        relay.publishPending();

        GetResponse mensagem = rabbit.esperar(COMANDO, 1, Duration.ofSeconds(10)).getFirst();
        assertThat(String.valueOf(mensagem.getProps().getHeaders().get("X-Correlation-Id"))).isEqualTo(id.toString());
    }

    @Test
    void deve_recusar_a_gravacao_fora_de_transacao() {
        // prova: o evento nasce com o dado, ou não nasce · mata: `append` que abre a própria transação
        assertThatThrownBy(() -> outbox.append(evento(COMANDO)))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(linhas()).isZero();
    }

    @Test
    void deve_nao_publicar_antes_do_commit_nem_depois_do_rollback() {
        // prova: nada sai do que não foi gravado · mata: publicar no `append`; `append` em REQUIRES_NEW
        TransactionTemplate tx = new TransactionTemplate(transacoes);
        tx.executeWithoutResult(s -> {
            outbox.append(evento(COMANDO));
            assertThat(CompletableFuture.supplyAsync(relay::publishPending).orTimeout(10, TimeUnit.SECONDS).join())
                    .isZero();
            assertThat(rabbit.esvaziar(COMANDO)).isEmpty();
            s.setRollbackOnly();
        });

        assertThat(linhas()).isZero();
        assertThat(relay.publishPending()).isZero();
        assertThat(rabbit.esvaziar(COMANDO)).isEmpty();
    }

    @Test
    void deve_publicar_o_evento_de_dominio_mesmo_sem_assinante() {
        // prova: D3, evento sem fila não fica preso · mata: `mandatory` também na `fintrack.events`
        gravar(evento("BankConnectionStatusChanged"));

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(pendentes()).isZero();
    }

    @Test
    void deve_entregar_o_evento_de_dominio_a_quem_assina() {
        // prova: exchange `fintrack.events` com o tipo como chave · mata: evento na exchange de comandos
        admin.initialize();
        String fila = "test-assinante-" + UUID.randomUUID();
        rabbit.comCanal(canal -> {
            canal.queueDeclare(fila, false, false, false, null);
            canal.queueBind(fila, "fintrack.events", "TransactionCreated");
            return null;
        });
        UUID id = gravar(evento("TransactionCreated"));

        relay.publishPending();

        assertThat(rabbit.esperar(fila, 1, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly(id.toString());
    }

    @Test
    void deve_deixar_pendente_o_comando_que_nenhuma_fila_recebe_e_publicar_os_outros() {
        // prova: mensagem sem rota não conta como publicada · mata: sem `mandatory` ou sem tratar o retorno
        UUID semRota = gravar(evento("integrations.inexistente"));
        UUID boa = gravar(evento(COMANDO));

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(publicada(semRota)).isFalse();
        assertThat(publicada(boa)).isTrue();
    }

    @Test
    void deve_deixar_pendente_quando_o_broker_recusa_a_mensagem() {
        // prova: publisher confirm negativo · mata: marcar ao terminar o `send`, sem esperar a confirmação
        gravar(evento(COMANDO));
        relay.publishPending();
        rabbit.esvaziar(COMANDO);
        String cheia = "test-cheia-" + UUID.randomUUID();
        rabbit.comCanal(canal -> {
            canal.queueDeclare(cheia, false, false, false,
                    Map.of("x-max-length", 0, "x-overflow", "reject-publish"));
            canal.queueBind(cheia, "fintrack.integrations", COMANDO);
            return null;
        });
        UUID id = gravar(evento(COMANDO));

        assertThat(relay.publishPending()).isZero();
        assertThat(publicada(id)).isFalse();

        rabbit.comCanal(canal -> {
            canal.queueDelete(cheia);
            return null;
        });
        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(publicada(id)).isTrue();
    }

    @Test
    void deve_seguir_para_os_outros_quando_o_broker_fecha_o_canal_por_causa_de_um_item() {
        // prova: erro de canal (exchange que sumiu) é falha daquele item; a conexão segue aberta · mata: tratar o
        // canal fechado como broker fora, que encerra a rodada e segura para sempre tudo o que vem depois
        gravar(evento(COMANDO));
        relay.publishPending();
        rabbit.esvaziar(COMANDO);
        rabbit.comCanal(canal -> {
            canal.exchangeDelete("fintrack.events");
            return null;
        });
        try {
            Instant base = relogio.instant().minus(Duration.ofMinutes(1));
            UUID semExchange = inserir("TransactionCreated", base, null);
            UUID comando = inserir(COMANDO, base.plusSeconds(1), null);

            relay.publishPending();

            assertThat(publicada(semExchange)).isFalse();
            assertThat(publicada(comando)).as("o comando atrás do item que falha").isTrue();
        } finally {
            rabbit.comCanal(canal -> canal.exchangeDeclare("fintrack.events", "topic", true));
        }
    }

    @Test
    void deve_soltar_os_presos_quando_a_exchange_volta_sem_esgotar_os_canais() {
        // prova: mais itens com 404 que os 2047 canais de uma conexão, e os bons entre eles saem · mata: canal morto
        // reaproveitado ou nunca devolvido, que vira «sem broker» no meio da rodada
        gravar(evento(COMANDO));
        relay.publishPending();
        rabbit.esvaziar(COMANDO);
        rabbit.comCanal(canal -> {
            canal.exchangeDelete("fintrack.events");
            return null;
        });
        try {
            Instant base = relogio.instant().minus(Duration.ofHours(1));
            for (int i = 0; i < 2100; i++) {
                inserir(i % 100 == 99 ? COMANDO : "TransactionCreated", base.plusMillis(i), null);
            }

            assertThat(relay.publishPending()).as("os 21 comandos entre os que falham").isEqualTo(21);
            assertThat(pendentes()).isEqualTo(2079);
        } finally {
            rabbit.comCanal(canal -> canal.exchangeDeclare("fintrack.events", "topic", true));
        }

        assertThat(relay.publishPending()).isEqualTo(2079);
        assertThat(pendentes()).isZero();
    }

    @Test
    void deve_manter_pendente_o_lote_cujo_commit_falha_e_publicar_de_novo() {
        // prova: ao menos uma vez quando a transação cai depois de publicar · mata: marca fora da transação do lote;
        // engolir a falha do commit e dar a linha por publicada
        UUID id = gravar(evento(COMANDO));
        jdbc.execute("create function m0061_commit() returns trigger language plpgsql as "
                + "$$ begin raise exception 'test-falha-do-commit'; end $$");
        jdbc.execute("create constraint trigger m0061_commit after update on outbox_events "
                + "deferrable initially deferred for each row execute function m0061_commit()");
        try {
            assertThatThrownBy(relay::publishPending).isInstanceOf(RuntimeException.class);
            assertThat(publicada(id)).isFalse();
        } finally {
            jdbc.execute("drop trigger m0061_commit on outbox_events");
            jdbc.execute("drop function m0061_commit()");
        }

        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(rabbit.esperar(COMANDO, 2, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly(id.toString(), id.toString());
    }

    @Test
    void deve_publicar_na_ordem_em_que_as_coisas_aconteceram_alem_de_um_lote() {
        // prova: ordem por `occurred_at` e a rodada passa dos 100 · mata: sem `order by`; um lote só
        List<Integer> ordem = new ArrayList<>();
        for (int i = 0; i < 230; i++) {
            ordem.add(i);
        }
        Collections.shuffle(ordem);
        Instant base = relogio.instant().minus(Duration.ofHours(1));
        String[] ids = new String[230];
        ordem.forEach(i -> ids[i] = inserir(COMANDO, base.plusSeconds(i), null).toString());

        assertThat(relay.publishPending()).isEqualTo(230);

        assertThat(rabbit.esperar(COMANDO, 230, Duration.ofSeconds(20)))
                .extracting(m -> m.getProps().getMessageId()).containsExactly(ids);
    }

    @Test
    void deve_pular_a_linha_que_outro_relay_travou() throws Exception {
        // prova: `for update skip locked` · mata: sem trava (publica a do outro); sem `skip locked` (espera e estoura)
        UUID doOutro = gravar(evento(COMANDO));
        UUID livre = gravar(evento(COMANDO));
        try (Connection outro = banco.getConnection(); Statement s = outro.createStatement()) {
            outro.setAutoCommit(false);
            s.execute("select 1 from outbox_events where id = '" + doOutro + "' for update");

            int publicadas = CompletableFuture.supplyAsync(relay::publishPending).get(10, TimeUnit.SECONDS);

            assertThat(publicadas).isEqualTo(1);
            assertThat(publicada(livre)).isTrue();
            assertThat(publicada(doOutro)).isFalse();
            outro.rollback();
        }
    }

    @Test
    void deve_entregar_cada_linha_uma_vez_quando_dois_relays_rodam_juntos() throws Exception {
        // prova: dois contêineres sem repetir quando nada falha · mata: ler sem trava e publicar o mesmo lote
        Instant base = relogio.instant();
        for (int i = 0; i < 400; i++) {
            inserir(COMANDO, base.plusMillis(i), null);
        }
        CompletableFuture<Integer> um = CompletableFuture.supplyAsync(relay::publishPending);
        CompletableFuture<Integer> outro = CompletableFuture.supplyAsync(relay::publishPending);

        assertThat(um.get(60, TimeUnit.SECONDS) + outro.get(60, TimeUnit.SECONDS)).isEqualTo(400);

        assertThat(rabbit.esperar(COMANDO, 400, Duration.ofSeconds(20)))
                .extracting(m -> m.getProps().getMessageId()).hasSize(400).doesNotHaveDuplicates();
    }

    @Test
    void deve_repetir_com_o_mesmo_id_quando_cai_entre_publicar_e_marcar_sem_segurar_as_outras() {
        // prova: at-least-once, identidade estável e item isolado · mata: marcar antes de publicar; id novo na
        // repetição; lote numa transação sem ponto de salvamento, que perde a marca das outras
        UUID presa = gravar(evento(COMANDO));
        UUID outra = gravar(evento(COMANDO));
        jdbc.execute("create function m0061_falha() returns trigger language plpgsql as "
                + "$$ begin raise exception 'test-falha-da-marcacao'; end $$");
        jdbc.execute("create trigger m0061 before update on outbox_events for each row when (old.id = '" + presa
                + "') execute function m0061_falha()");
        try {
            relay.publishPending();

            assertThat(publicada(presa)).isFalse();
            assertThat(publicada(outra)).isTrue();
        } finally {
            jdbc.execute("drop trigger m0061 on outbox_events");
            jdbc.execute("drop function m0061_falha()");
        }

        relay.publishPending();

        assertThat(publicada(presa)).isTrue();
        assertThat(rabbit.esperar(COMANDO, 3, Duration.ofSeconds(10)))
                .extracting(m -> m.getProps().getMessageId())
                .containsExactlyInAnyOrder(presa.toString(), presa.toString(), outra.toString());
    }

    @Test
    void deve_apagar_so_o_que_foi_publicado_ha_mais_de_7_dias() {
        // prova: retenção no SQL · mata: apagar pendente antiga; comparar por `occurred_at`; apagar tudo publicado
        Instant agora = relogio.instant();
        Instant antiga = agora.minus(Duration.ofDays(30));
        inserir(COMANDO, antiga, agora.minus(Duration.ofDays(8)));
        UUID recente = inserir(COMANDO, antiga, agora.minus(Duration.ofDays(6)));
        UUID pendente = inserir(COMANDO, antiga, null);

        assertThat(relay.purgePublished()).isEqualTo(1);

        assertThat(jdbc.queryForList("select id from outbox_events", UUID.class))
                .containsExactlyInAnyOrder(recente, pendente);
    }

    @Test
    void deve_expor_quantas_esperam_e_a_idade_da_mais_antiga() throws Exception {
        // prova: o broker parado aparece na métrica · mata: contar as publicadas; idade da mais nova; sem as métricas
        Instant agora = relogio.instant();
        inserir(COMANDO, agora.minus(Duration.ofHours(1)), null);
        inserir(COMANDO, agora.minus(Duration.ofMinutes(1)), null);
        inserir(COMANDO, agora.minus(Duration.ofDays(2)), agora);

        String scrape = scrape();

        assertThat(metrica(scrape, "fintrack_outbox_pendentes")).isEqualTo(2);
        assertThat(metrica(scrape, "fintrack_outbox_idade_do_mais_antigo_seconds")).isBetween(3600d, 3700d);
        jdbc.update("delete from outbox_events");
        assertThat(metrica(scrape(), "fintrack_outbox_idade_do_mais_antigo_seconds")).isZero();
    }

    @Test
    void deve_ter_4_threads_no_agendador() {
        // prova: o relay de segundo em segundo não espera um job longo · mata: a thread única de hoje
        assertThat(agendador.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);
    }

    private static OutboxEvent evento(String tipo) {
        return new OutboxEvent("BankConnection", CONEXAO, tipo, Map.of("connectionId", CONEXAO));
    }

    private UUID gravar(OutboxEvent evento) {
        return new TransactionTemplate(transacoes).execute(s -> outbox.append(evento));
    }

    private UUID inserir(String tipo, Instant ocorrido, Instant publicado) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into outbox_events (id, aggregate_type, aggregate_id, event_type, payload, occurred_at, "
                + "published_at) values (?, 'BankConnection', ?, ?, ?::jsonb, ?, ?)", id, CONEXAO, tipo,
                "{\"version\":1,\"correlationId\":\"" + id + "\",\"data\":{}}", Timestamp.from(ocorrido),
                publicado == null ? null : Timestamp.from(publicado));
        return id;
    }

    private int linhas() {
        return jdbc.queryForObject("select count(*) from outbox_events", Integer.class);
    }

    private int pendentes() {
        return jdbc.queryForObject("select count(*) from outbox_events where published_at is null", Integer.class);
    }

    private boolean publicada(UUID id) {
        return jdbc.queryForObject("select published_at is not null from outbox_events where id = ?", Boolean.class, id);
    }

    private String scrape() throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + portaDeGestao + "/actuator/prometheus")).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }

    private static double metrica(String scrape, String nome) {
        Matcher m = Pattern.compile("(?m)^" + nome + "(?:\\{[^}]*})? (\\S+)$").matcher(scrape);
        assertThat(m.find()).as("métrica %s", nome).isTrue();
        return Double.parseDouble(m.group(1));
    }

    private static Map<String, Object> json(String texto) {
        return new Yaml().load(texto);
    }
}
