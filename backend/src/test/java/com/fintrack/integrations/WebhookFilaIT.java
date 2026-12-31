package com.fintrack.integrations;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.Conexoes.Sessao;
import com.fintrack.integrations.application.port.in.ProcessWebhook;
import com.fintrack.integrations.application.port.in.PurgeWebhookEvents;
import com.fintrack.integrations.application.port.out.LinkedConnections;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.shared.outbox.OutboxRelay;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RabbitDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.PurgeDeletedAccounts;
import com.fintrack.users.domain.event.AccountPurging;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** M-0068: do aviso ao consumidor, por um broker de verdade, num vhost e num banco só desta classe. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import({RelogioDeTeste.class, WebhookFilaIT.NoMeioDoExpurgo.class})
@ExtendWith(OutputCaptureExtension.class)
@Tag("mensageria")
class WebhookFilaIT extends ComAgregador {

    private static final String PEDIDOS = "integrations.sync-requested";
    private static final String MORTAS = "integrations.webhook-received.dlq";
    private static final Duration ATE = Duration.ofSeconds(45);

    private static RabbitDeTeste rabbit;

    /** O que o caso do expurgo faz com a conta já travada, antes de qualquer ouvinte apagar. */
    static class NoMeioDoExpurgo {

        static final AtomicReference<Runnable> PASSO = new AtomicReference<>(() -> { });

        @EventListener
        @Order(Ordered.HIGHEST_PRECEDENCE)
        void antesDeApagar(AccountPurging evento) {
            PASSO.getAndSet(() -> { }).run();
        }
    }


    @DynamicPropertySource
    static void isolado(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
        rabbit = RabbitDeTeste.vhostNovo();
        rabbit.registrar(registro);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Autowired
    OutboxRelay relay;

    @Autowired
    PurgeWebhookEvents expurgo;

    @Autowired
    ProcessWebhook processamento;

    @Autowired
    LinkedConnections conexoes;

    @Autowired
    PurgeDeletedAccounts expurgoDeContas;

    @Value("${local.server.port}")
    int porta;

    @Value("${FINTRACK_WEBHOOK_SECRET_SIMULADO}")
    String segredo;

    private Webhooks provedor;

    @BeforeEach
    void abrir() {
        provedor = new Webhooks(porta, segredo);
    }

    @AfterEach
    void fechar() {
        provedor.close();
    }

    /** Uma conexão de verdade, pela API, com a credencial cifrada. */
    private UUID conexao(Sessao s, ApiClient api) {
        var r = Conexoes.iniciar(api, s, NUBANK);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return UUID.fromString(r.jsonPath().getString("id"));
    }

    private ApiClient api() {
        return ApiClient.semContrato(porta);
    }

    private void oProvedorDiz(UUID conexao, int status, String corpo) {
        PROVEDOR.stubFor(get(urlPathEqualTo("/sim/v1/connections/sim-" + conexao)).willReturn(aResponse()
                .withStatus(status).withHeader("Content-Type", "application/json").withBody(corpo)));
    }

    private static String estado(String estado) {
        return "{\"status\":\"" + estado + "\",\"consentExpiresAt\":\"2099-01-01T00:00:00Z\"}";
    }

    private int consultas(UUID conexao) {
        return PROVEDOR.findAll(getRequestedFor(urlPathEqualTo("/sim/v1/connections/sim-" + conexao))).size();
    }

    private String avisar(String tipo, String referencia) {
        String evento = Webhooks.idDeEvento();
        assertThat(provedor.assinado(Webhooks.corpo(evento, tipo, referencia, relogio.instant()), relogio.instant())
                .statusCode()).isEqualTo(202);
        relay.publishPending();
        return evento;
    }

    private Map<String, Object> linha(String evento) {
        return jdbc.queryForMap("select id, status, attempts, last_error, bank_connection_id, user_id "
                + "from webhook_events where external_event_id = ?", evento);
    }

    private Map<String, Object> esperar(String evento, String status) {
        Awaitility.await().atMost(ATE).untilAsserted(() -> assertThat(linha(evento).get("status")).isEqualTo(status));
        return linha(evento);
    }

    private Map<String, Object> conexaoNoBanco(UUID id) {
        return jdbc.queryForMap("select status, status_reason, credentials_enc is not null as com_credencial, "
                + "consent_expires_at is not null as com_prazo from bank_connections where id = ?", id);
    }

    private int pedidosDeSincronizacao(UUID conexao) {
        return jdbc.queryForObject("select count(*) from outbox_events where event_type = ? and aggregate_id = ?",
                Integer.class, PEDIDOS, conexao);
    }

    @Test
    void deve_pedir_a_sincronizacao_na_fila_com_so_os_ids() {
        // prova: consumidor, vínculo e a porta para a M-0067 (o outbox; a fila é do consumidor dela) · mata: evento sem
        // dono; pedido direto ao provedor; referência ou dado do provedor no comando; contrato da fila trocado
        Sessao s = Conexoes.consentida(api());
        UUID id = conexao(s, api());

        Map<String, Object> l = esperar(avisar("transactions.available", "sim-" + id), "PROCESSED");
        relay.publishPending();

        assertThat(l).containsEntry("bank_connection_id", id).containsEntry("user_id", s.usuario())
                .containsEntry("attempts", 1);
        assertThat(pedidosDeSincronizacao(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select (payload->'data') = jsonb_build_object('connectionId', ?::text, "
                + "'userId', ?::text) and published_at is not null from outbox_events where event_type = ? "
                + "and aggregate_id = ?", Boolean.class, id.toString(), s.usuario().toString(), PEDIDOS, id)).isTrue();
        assertThat(consultas(id)).isZero();

        // prova: a reentrega conta a tentativa e não desfaz o PROCESSED no banco · mata: «status = 'PUBLISHED'» sem o
        // CASE em startAttempt
        processamento.process((UUID) l.get("id"));

        assertThat(jdbc.queryForMap("select status, attempts from webhook_events where id = ?", l.get("id")))
                .containsEntry("status", "PROCESSED").containsEntry("attempts", 2);
        assertThat(pedidosDeSincronizacao(id)).isEqualTo(1);
    }

    @Test
    void deve_consultar_o_estado_e_aplicar_a_transicao_com_trilha_e_evento() {
        // prova: PENDING vira ACTIVE e depois REVOKED, com a credencial apagada; o aviso atrasado não desfaz · mata:
        // estado tirado do corpo do aviso; sem trilha ou outbox; credencial guardada depois de revogada; REVOKED
        // reaberta por aviso fora de ordem; aviso ACTIVE sem pedir a primeira sincronização
        Sessao s = Conexoes.consentida(api());
        UUID id = conexao(s, api());
        oProvedorDiz(id, 200, estado("ACTIVE"));

        esperar(avisar("connection.changed", "sim-" + id), "PROCESSED");

        assertThat(conexaoNoBanco(id)).containsEntry("status", "ACTIVE").containsEntry("com_prazo", true)
                .containsEntry("com_credencial", true);
        assertThat(pedidosDeSincronizacao(id)).isEqualTo(1);

        oProvedorDiz(id, 200, estado("REVOKED"));
        esperar(avisar("connection.changed", "sim-" + id), "PROCESSED");

        assertThat(conexaoNoBanco(id)).containsEntry("status", "REVOKED")
                .containsEntry("status_reason", "PROVIDER_REVOKED").containsEntry("com_credencial", false);
        assertThat(jdbc.queryForList("select details->>'status' from audit_log where entity_id = ? "
                + "and action = 'BANK_CONNECTION_STATUS_CHANGED' order by id", String.class, id))
                .containsExactly("ACTIVE", "REVOKED");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ? "
                + "and event_type = 'BankConnectionStatusChanged'", Integer.class, id)).isEqualTo(3);

        int antes = consultas(id);
        oProvedorDiz(id, 200, estado("ACTIVE"));
        esperar(avisar("connection.changed", "sim-" + id), "PROCESSED");
        esperar(avisar("transactions.available", "sim-" + id), "PROCESSED");

        assertThat(conexaoNoBanco(id)).containsEntry("status", "REVOKED");
        assertThat(consultas(id)).isEqualTo(antes);
        assertThat(pedidosDeSincronizacao(id)).isEqualTo(1);
    }

    @Test
    void deve_esperar_a_conexao_que_ainda_nao_foi_commitada() {
        // prova: o aviso que chega antes do commit do POST é tentado de novo · mata: IGNORED na primeira; DLQ
        String referencia = "sim-test-" + UUID.randomUUID();
        String evento = avisar("transactions.available", referencia);
        Awaitility.await().atMost(ATE).pollInterval(Duration.ofMillis(100))
                .until(() -> (int) linha(evento).get("attempts") >= 1);
        assertThat(linha(evento)).containsEntry("status", "PUBLISHED").containsEntry("user_id", null);

        Sessao s = Conexoes.consentida(api());
        jdbc.update("insert into bank_connections (id, user_id, provider, provider_connection_ref, status, "
                + "created_at, updated_at, version) values (?, ?, 'simulado', ?, 'PENDING', now(), now(), 0)",
                UUID.randomUUID(), s.usuario(), referencia);

        assertThat(esperar(evento, "PROCESSED")).containsEntry("user_id", s.usuario());
    }

    @Test
    void deve_desistir_na_quinta_tentativa_da_conexao_desconhecida_sem_dlq() {
        // prova: 5 tentativas e IGNORED · mata: 4 ou 6; mensagem na DLQ; evento preso em PUBLISHED
        String evento = avisar("connection.changed", "sim-test-" + UUID.randomUUID());

        Map<String, Object> l = esperar(evento, "IGNORED");

        assertThat(l).containsEntry("attempts", 5).containsEntry("bank_connection_id", null);
        assertThat(rabbit.esvaziar(MORTAS)).extracting(m -> new String(m.getBody(), StandardCharsets.UTF_8))
                .noneMatch(corpo -> corpo.contains(l.get("id").toString()));
    }

    @Test
    void deve_mandar_a_dlq_e_marcar_failed_quando_o_provedor_segue_fora(CapturedOutput log) {
        // prova: retry e DLQ com o provedor em 500, só com a classe do erro · mata: engolir a falha; FAILED na
        // primeira; texto do provedor em last_error
        Sessao s = Conexoes.consentida(api());
        UUID id = conexao(s, api());
        oProvedorDiz(id, 500, "test-mensagem-do-provedor");

        String evento = avisar("connection.changed", "sim-" + id);
        Map<String, Object> l = esperar(evento, "FAILED");

        assertThat(l).containsEntry("attempts", 5);
        assertThat((String) l.get("last_error")).endsWith("ProviderUnavailableException")
                .doesNotContain("test-mensagem");
        assertThat(conexaoNoBanco(id)).containsEntry("status", "PENDING");
        Awaitility.await().atMost(ATE).untilAsserted(() -> assertThat(rabbit.esvaziar(MORTAS))
                .extracting(m -> new String(m.getBody(), StandardCharsets.UTF_8))
                .anyMatch(corpo -> corpo.contains(l.get("id").toString())));
        assertThat(log.getAll()).doesNotContain(evento, "sim-" + id, "test-mensagem-do-provedor",
                "test-credencial-" + id);
    }

    private Map<String, Object> prazoEVersao(UUID id) {
        return jdbc.queryForMap("select status, status_reason, consent_expires_at, version, "
                + "credentials_enc is not null as com_credencial from bank_connections where id = ?", id);
    }

    @Test
    void deve_renovar_so_o_prazo_quando_o_estado_nao_muda() {
        // prova: M-0068, emenda de 2026-12-30: prazo novo sem transição é gravado, sem trilha nem evento · mata: não
        // gravar; trilha ou outbox na renovação; limpar o motivo ou a credencial
        Sessao s = Conexoes.consentida(api());
        UUID id = conexao(s, api());
        oProvedorDiz(id, 200, estado("ACTIVE"));
        esperar(avisar("connection.changed", "sim-" + id), "PROCESSED");
        long eventos = jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Long.class,
                id);

        oProvedorDiz(id, 200, "{\"status\":\"ACTIVE\",\"consentExpiresAt\":\"2098-06-15T12:00:00Z\"}");
        esperar(avisar("connection.changed", "sim-" + id), "PROCESSED");

        assertThat(prazoEVersao(id)).containsEntry("status", "ACTIVE").containsEntry("status_reason", null)
                .containsEntry("com_credencial", true)
                .containsEntry("consent_expires_at", Timestamp.from(Instant.parse("2098-06-15T12:00:00Z")));
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = ? "
                + "and action = 'BANK_CONNECTION_STATUS_CHANGED'", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Long.class, id))
                .isEqualTo(eventos);
    }

    @Test
    void deve_gravar_so_a_partir_do_estado_lido_e_nada_sem_mudanca() {
        // prova: a gravação é condicional no banco · mata: «and status = ?» fora do SQL; versão nova sem mudança;
        // motivo apagado na renovação; conexão excluída ou de outro provedor achada pela referência
        Sessao s = Conexoes.consentida(api());
        UUID id = conexao(s, api());
        Instant um = Instant.parse("2097-01-01T00:00:00Z");
        Instant dois = Instant.parse("2096-01-01T00:00:00Z");

        assertThat(conexoes.update(id, ConnectionStatus.ACTIVE, ConnectionStatus.REVOKED, "PROVIDER_REVOKED", um,
                relogio.instant())).isFalse();
        assertThat(prazoEVersao(id)).containsEntry("status", "PENDING").containsEntry("com_credencial", true);

        assertThat(conexoes.update(id, ConnectionStatus.PENDING, ConnectionStatus.ERROR, "CONSENT_EXPIRED", um,
                relogio.instant())).isTrue();
        Object versao = prazoEVersao(id).get("version");

        assertThat(conexoes.update(id, ConnectionStatus.ERROR, ConnectionStatus.ERROR, null, um, relogio.instant()))
                .isFalse();
        assertThat(conexoes.update(id, ConnectionStatus.ERROR, ConnectionStatus.ERROR, null, null,
                relogio.instant())).isFalse();
        assertThat(prazoEVersao(id)).containsEntry("version", versao);

        assertThat(conexoes.update(id, ConnectionStatus.ERROR, ConnectionStatus.ERROR, null, dois,
                relogio.instant())).isTrue();
        assertThat(prazoEVersao(id)).containsEntry("status_reason", "CONSENT_EXPIRED")
                .containsEntry("consent_expires_at", Timestamp.from(dois));

        assertThat(conexoes.findByRef("outro", "sim-" + id)).isEmpty();
        assertThat(conexoes.findByRef("simulado", "sim-" + id)).isPresent();
        jdbc.update("update bank_connections set deleted_at = now() where id = ?", id);
        assertThat(conexoes.findByRef("simulado", "sim-" + id)).isEmpty();
        assertThat(conexoes.update(id, ConnectionStatus.ERROR, ConnectionStatus.ACTIVE, null, um,
                relogio.instant())).isFalse();
    }

    private boolean alguemEsperandoTrava() {
        jdbc.execute("select pg_stat_clear_snapshot()");
        return jdbc.queryForObject("select count(*) from pg_stat_activity where datname = current_database() "
                + "and wait_event_type = 'Lock'", Integer.class) > 0;
    }

    @Test
    void deve_expurgar_a_conta_no_maximo_na_rodada_seguinte_com_um_aviso_em_processamento() {
        // prova: um aviso processado no meio do expurgo não deixa a conta presa. Hoje os dois entram em deadlock neste
        // entrelaçamento (o consumidor trava a conexão antes do dono) e a primeira rodada é desfeita · mata: aviso que
        // fica ligado e impede o expurgo para sempre; expurgo que não apaga o aviso ligado pelo consumidor
        Sessao s = Conexoes.consentida(api());
        UUID id = conexao(s, api());
        UUID aviso = UUID.randomUUID();
        jdbc.update("insert into webhook_events (id, provider, external_event_id, signed_at, received_at, payload, "
                + "status) values (?, 'simulado', ?, now(), now(), jsonb_build_object('type', "
                + "'TRANSACTIONS_AVAILABLE', 'connectionId', ?::text), 'RECEIVED')", aviso, "test-" + aviso,
                "sim-" + id);
        jdbc.update("update users set status = 'PENDING_DELETION', deleted_at = ? where id = ?",
                Timestamp.from(relogio.instant().minus(Duration.ofDays(31))), s.usuario());
        AtomicReference<CompletableFuture<Void>> consumo = new AtomicReference<>();
        NoMeioDoExpurgo.PASSO.set(() -> {
            consumo.set(CompletableFuture.runAsync(() -> processamento.process(aviso)));
            Awaitility.await().atMost(Duration.ofSeconds(20)).pollInSameThread()
                    .until(() -> consumo.get().isDone() || alguemEsperandoTrava());
            // passa do deadlock_timeout: a checagem do consumidor já rodou, e quem perder é quem fechar o ciclo
            Awaitility.await().pollDelay(Duration.ofMillis(1_500)).atMost(Duration.ofSeconds(5)).until(() -> true);
        });

        expurgoDeContas.purge();

        assertThat(consumo.get()).as("o expurgo chegou a esta conta").isNotNull();
        // o consumidor pode falhar: se o expurgo venceu, a conexão deixou de existir, e a fila repete
        consumo.get().handle((ok, falha) -> ok).orTimeout(30, TimeUnit.SECONDS).join();

        expurgoDeContas.purge();

        assertThat(jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, s.usuario()))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from bank_connections where id = ?", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from webhook_events where user_id = ?", Integer.class,
                s.usuario())).isZero();
    }

    @Test
    void deve_apagar_so_o_evento_com_mais_de_90_dias() {
        // prova: D8 contra o relógio da aplicação · mata: now() do banco; apagar por status; prazo trocado
        String velho = "test-velho-" + UUID.randomUUID();
        String novo = "test-novo-" + UUID.randomUUID();
        for (var caso : Map.of(velho, Duration.ofDays(91), novo, Duration.ofDays(89)).entrySet()) {
            Timestamp quando = Timestamp.from(relogio.instant().minus(caso.getValue()));
            jdbc.update("insert into webhook_events (id, provider, external_event_id, signed_at, received_at, "
                    + "payload, status) values (?, 'simulado', ?, ?, ?, '{}'::jsonb, 'RECEIVED')", UUID.randomUUID(),
                    caso.getKey(), quando, quando);
        }

        assertThat(expurgo.purge()).isEqualTo(1);

        assertThat(jdbc.queryForList("select external_event_id from webhook_events where external_event_id in (?, ?)",
                String.class, velho, novo)).containsExactly(novo);
    }
}
