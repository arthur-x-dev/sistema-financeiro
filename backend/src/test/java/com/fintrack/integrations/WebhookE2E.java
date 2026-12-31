package com.fintrack.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.TestClock;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0068, E2E 4: o aviso assinado entra uma vez; repetido, forjado ou velho não entra. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class WebhookE2E extends ComAgregador {

    private static final int TETO = 256 * 1024;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Value("${local.server.port}")
    int porta;

    @Value("${FINTRACK_WEBHOOK_SECRET_SIMULADO}")
    String segredo;

    private Webhooks provedor;
    private final String evento = Webhooks.idDeEvento();

    @BeforeEach
    void abrir() {
        provedor = new Webhooks(porta, segredo);
    }

    @AfterEach
    void fechar() {
        provedor.close();
    }

    private byte[] corpo() {
        return Webhooks.corpo(evento, "transactions.available", "sim-test-" + evento, relogio.instant());
    }

    private List<Map<String, Object>> gravados() {
        return jdbc.queryForList("select id, provider, bank_connection_id, user_id, attempts, "
                + "payload::text as payload from webhook_events where external_event_id = ?", evento);
    }

    private int publicacoes() {
        return jdbc.queryForObject("select count(*) from outbox_events where event_type = "
                + "'integrations.webhook-received' and aggregate_id in "
                + "(select id from webhook_events where external_event_id = ?)", Integer.class, evento);
    }

    private static byte[] doTamanho(byte[] corpo, int tamanho) {
        byte[] cheio = Arrays.copyOf(corpo, tamanho);
        Arrays.fill(cheio, corpo.length, tamanho, (byte) ' ');
        return cheio;
    }

    private static void problema(HttpResponse<String> r, int status, String codigo) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(r.body()).contains("\"urn:fintrack:problem:" + codigo + "\"");
    }

    @Test
    void deve_aceitar_o_aviso_uma_vez_e_responder_200_a_repeticao() {
        // prova: 202 no novo e 200 no repetido, um evento e uma publicação só com id · mata: repetição publicada de
        // novo; 409 ou 500 na repetição; corpo inteiro gravado
        byte[] corpo = corpo();

        HttpResponse<String> novo = provedor.assinado(corpo, relogio.instant());
        HttpResponse<String> repetido = provedor.assinado(corpo, relogio.instant());

        assertThat(novo.statusCode()).as(novo.body()).isEqualTo(202);
        assertThat(repetido.statusCode()).as(repetido.body()).isEqualTo(200);
        assertThat(novo.body() + repetido.body()).isEmpty();
        assertThat(gravados()).singleElement().satisfies(l -> {
            assertThat(l.get("provider")).isEqualTo("simulado");
            assertThat((String) l.get("payload")).contains(evento, "TRANSACTIONS_AVAILABLE", "sim-test-" + evento)
                    .doesNotContain("transactions.available");
        });
        assertThat(publicacoes()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select (payload->'data')::text from outbox_events where aggregate_id = ?",
                String.class, gravados().getFirst().get("id")))
                .isEqualTo("{\"webhookEventId\": \"" + gravados().getFirst().get("id") + "\"}");
    }

    @Test
    void deve_recusar_com_o_mesmo_401_os_tres_motivos_sem_gravar_nem_logar_o_que_veio(CapturedOutput log) {
        // prova: assinatura de outro segredo, fora da janela e cabeçalho ausente ou repetido têm o mesmo corpo · mata:
        // detalhe que distingue; linha gravada na recusa; corpo ou assinatura no log; só o primeiro X-Signature lido
        byte[] corpo = corpo();
        Instant agora = relogio.instant();
        String boa = Webhooks.assinatura(segredo, agora, corpo);
        String alheia = Webhooks.assinatura("segredo-test-de-outra-pessoa-000000", agora, corpo);
        String velha = Webhooks.assinatura(segredo, agora.minusSeconds(400), corpo);

        List<HttpResponse<String>> recusas = List.of(provedor.enviar(Webhooks.SIMULADO, corpo, alheia),
                provedor.enviar(Webhooks.SIMULADO, corpo, velha), provedor.enviar(Webhooks.SIMULADO, corpo),
                provedor.enviar(Webhooks.SIMULADO, corpo, boa, boa));

        recusas.forEach(r -> problema(r, 401, "unauthenticated"));
        assertThat(recusas.stream().map(r -> r.body().replaceAll("\"correlationId\":\"[^\"]*\"", "")).distinct())
                .hasSize(1);
        assertThat(gravados()).isEmpty();
        assertThat(log.getAll()).doesNotContain(evento, alheia.substring(alheia.indexOf("v1=") + 3),
                velha.substring(velha.indexOf("v1=") + 3), segredo);
    }

    @Test
    void deve_recusar_com_400_o_assinado_e_ilegivel_e_404_no_provedor_desconhecido() {
        // prova: passos 1 e 6 · mata: 500 no JSON quebrado; 400 como validation; rota de qualquer provedor aceita
        byte[] lixo = ("{quebrado " + evento).getBytes(StandardCharsets.UTF_8);
        byte[] corpo = corpo();

        problema(provedor.assinado(lixo, relogio.instant()), 400, "request-rejected");
        for (String outro : List.of("outro", "SIMULADO", "simulado%20")) {
            problema(provedor.enviar("/api/v1/webhooks/" + outro, corpo,
                    Webhooks.assinatura(segredo, relogio.instant(), corpo)), 404, "not-found");
        }
        assertThat(gravados()).isEmpty();
    }

    @Test
    void deve_aceitar_exatamente_256_kib_e_recusar_um_byte_a_mais_com_e_sem_content_length() {
        // prova: passo 3, o teto é sobre o que chega · mata: confiar no Content-Length; «>=» no teto; assinatura
        // conferida sobre o corpo truncado; 401 antes do 413
        byte[] no = doTamanho(corpo(), TETO);
        byte[] acima = doTamanho(corpo(), TETO + 1);
        Instant agora = relogio.instant();

        problema(provedor.assinado(acima, agora), 413, "content-too-large");
        problema(provedor.semTamanho(acima, Webhooks.assinatura(segredo, agora, acima)), 413, "content-too-large");
        problema(provedor.semTamanho(doTamanho(corpo(), 4 * TETO), "t=1,v1=nada"), 413, "content-too-large");
        assertThat(gravados()).isEmpty();
        assertThat(provedor.semTamanho(no, Webhooks.assinatura(segredo, agora, no)).statusCode()).isEqualTo(202);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded", "text/plain", "multipart/form-data; boundary=x"})
    void deve_conferir_os_bytes_qualquer_que_seja_o_content_type(String tipo) {
        // prova: nenhuma camada lê o corpo antes · mata: filtro ou conversor que consome o formulário; consumes que
        // responde 415
        byte[] corpo = corpo();

        HttpResponse<String> r = provedor.comTipo(tipo, corpo, Webhooks.assinatura(segredo, relogio.instant(), corpo));

        assertThat(r.statusCode()).as(r.body()).isEqualTo(202);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "PUT", "PATCH", "DELETE"})
    void deve_exigir_token_em_qualquer_outro_verbo_da_rota(String verbo) throws Exception {
        // prova: a rota é pública só em POST · mata: liberar o caminho inteiro em SecurityConfig (405 no lugar do 401)
        HttpRequest pedido = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + porta + Webhooks.SIMULADO))
                .timeout(Duration.ofSeconds(30)).method(verbo, HttpRequest.BodyPublishers.noBody()).build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            problema(http.send(pedido, HttpResponse.BodyHandlers.ofString()), 401, "unauthenticated");
        }
    }

    @Test
    void deve_barrar_o_ip_depois_de_60_recusas_e_so_ele() {
        // prova: passo 2; só a recusa conta, e a rota não gasta nem usa as outras cotas · mata: contar todo pedido;
        // cota global e não por IP; 429 depois da leitura do corpo; sem Retry-After
        byte[] corpo = corpo();
        Instant agora = relogio.instant();
        for (int i = 0; i < 70; i++) {
            assertThat(provedor.assinado(corpo, agora).statusCode()).as("aceitos não contam, %d", i).isIn(200, 202);
        }
        for (int i = 0; i < 60; i++) {
            assertThat(provedor.enviar(Webhooks.SIMULADO, corpo).statusCode()).as("recusa %d", i).isEqualTo(401);
        }

        HttpResponse<String> barrado = provedor.enviar(Webhooks.SIMULADO, corpo);
        problema(barrado, 429, "rate-limited");
        assertThat(barrado.headers().firstValue("Retry-After")).isPresent();
        problema(provedor.assinado(corpo, agora), 429, "rate-limited");
        problema(provedor.assinado(doTamanho(corpo, TETO + 1), agora), 429, "rate-limited");
        problema(provedor.enviar("/api/v1/webhooks/outro", corpo), 404, "not-found");
        try (Webhooks outroIp = new Webhooks(porta, segredo)) {
            assertThat(outroIp.assinado(corpo, agora).statusCode()).isEqualTo(200);
        }

        relogio.avancar(Duration.ofMinutes(1));
        assertThat(provedor.assinado(corpo, relogio.instant()).statusCode()).isEqualTo(200);
    }
}
