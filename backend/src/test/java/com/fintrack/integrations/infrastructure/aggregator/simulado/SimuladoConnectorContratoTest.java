package com.fintrack.integrations.infrastructure.aggregator.simulado;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fintrack.integrations.contrato.BankConnectorContrato;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionRequest;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ConnectionState;
import com.fintrack.integrations.domain.port.ConsentRevokedException;
import com.fintrack.integrations.domain.port.ExternalAccount;
import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.Handoff;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.integrations.infrastructure.aggregator.http.UmPorVez;
import com.fintrack.shared.money.Money;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A suíte de contrato sobre o {@code simulado}, mais o que é só do contrato dele (docs/integrations.md). */
class SimuladoConnectorContratoTest extends BankConnectorContrato {

    private static final String CONEXAO = "/sim/v1/connections/" + REFERENCIA;
    private static final String SEGREDO_DA_CONEXAO = "X-Connection-Secret";

    @Override
    protected String provedor() {
        return "simulado";
    }

    @Override
    protected MappingBuilder pedidoDeToken() {
        return post(urlPathEqualTo("/sim/v1/token"));
    }

    @Override
    protected String corpoDoToken(String accessToken) {
        return "{\"accessToken\":\"" + accessToken + "\",\"tokenType\":\"Bearer\",\"expiresIn\":3600}";
    }

    @Override
    protected MappingBuilder comToken(MappingBuilder pedido, String accessToken) {
        return pedido.withHeader("Authorization", equalTo("Bearer " + accessToken));
    }

    @Override
    protected MappingBuilder pedidoDeInicio() {
        return post(urlPathEqualTo("/sim/v1/connections"));
    }

    private static String corpoDoInicio(String referencia, String credencialDaConexao, String handoff) {
        return "{\"connectionId\":\"" + referencia + "\",\"connectionSecret\":\"" + credencialDaConexao
                + "\",\"handoff\":" + handoff + ",\"campoNovo\":true}";
    }

    @Override
    protected ResponseDefinitionBuilder inicioCriado(String referencia, String credencialDaConexao, String endereco,
            Instant expira) {
        return okJson(corpoDoInicio(referencia, credencialDaConexao,
                "{\"type\":\"REDIRECT\",\"url\":\"" + endereco + "\",\"expiresAt\":\"" + expira + "\"}"))
                .withStatus(201);
    }

    @Override
    protected MappingBuilder pedidoDeEstado() {
        return get(urlPathEqualTo(CONEXAO));
    }

    @Override
    protected String corpoDoEstado(ConnectionStatus estado, Instant prazo) {
        return "{\"status\":\"" + estado.name() + "\",\"consentExpiresAt\":\"" + prazo + "\"}";
    }

    @Override
    protected MappingBuilder pedidoDeContas() {
        return get(urlPathEqualTo(CONEXAO + "/accounts"));
    }

    @Override
    protected String corpoDeContas(List<Conta> contas) {
        return contas.stream().map(c -> {
            String saldo = c.saldo();
            if (saldo != null && c.tipo() == ExternalAccount.Type.CREDIT_CARD) {
                // o contrato manda a dívida, positiva quando a pessoa deve
                saldo = saldo.startsWith("-") ? saldo.substring(1) : "-" + saldo;
            }
            return "{\"accountId\":\"" + c.id() + "\",\"type\":\"" + c.tipo().name().toLowerCase(Locale.ROOT)
                    + "\",\"name\":\"" + c.nome() + "\",\"currency\":\"" + c.moeda() + "\""
                    + (c.finalDaConta() == null ? "" : ",\"lastFour\":\"" + c.finalDaConta() + "\"")
                    + (saldo == null ? "" : ",\"balance\":\"" + saldo + "\"") + "}";
        }).collect(Collectors.joining(",", "{\"items\":[", "]}"));
    }

    @Override
    protected MappingBuilder pedidoDePagina(String cursor) {
        MappingBuilder pedido = get(urlPathEqualTo(CONEXAO + "/transactions"));
        return cursor == null
                ? pedido.withQueryParam("cursor", com.github.tomakehurst.wiremock.client.WireMock.absent())
                : pedido.withQueryParam("cursor", equalTo(cursor));
    }

    private static String corpoDoItem(Item i) {
        return "{\"transactionId\":\"" + i.id() + "\",\"accountId\":\"" + i.conta() + "\",\"status\":\""
                + (i.pendente() ? "pending" : "posted") + "\",\"amount\":\"" + i.valor() + "\",\"currency\":\""
                + i.moeda() + "\",\"bookedAt\":\"" + i.quando() + "\",\"description\":\"" + i.descricao() + "\""
                + (i.estabelecimento() == null ? "" : ",\"merchantName\":\"" + i.estabelecimento() + "\"") + "}";
    }

    @Override
    protected String corpoDePagina(List<Item> itens, String proximo) {
        return itens.stream().map(SimuladoConnectorContratoTest::corpoDoItem)
                .collect(Collectors.joining(",", "{\"items\":[", "]"
                        + (proximo == null ? "" : ",\"nextCursor\":\"" + proximo + "\"") + "}"));
    }

    @Override
    protected MappingBuilder pedidoDeRevogacao() {
        return delete(urlPathEqualTo(CONEXAO));
    }

    @Override
    protected ResponseDefinitionBuilder revogada() {
        return aResponse().withStatus(204);
    }

    @Override
    protected ResponseDefinitionBuilder revogacaoRepetida() {
        return erroDoSimulado(404, "connection_not_found");
    }

    @Override
    protected ResponseDefinitionBuilder consentimentoExpirado() {
        return erroDoSimulado(403, "consent_expired");
    }

    @Override
    protected ResponseDefinitionBuilder consentimentoRevogado() {
        return erroDoSimulado(403, "consent_revoked");
    }

    @Override
    protected ResponseDefinitionBuilder tokenRecusado() {
        return erroDoSimulado(401, "invalid_token");
    }

    @Override
    protected ResponseDefinitionBuilder clienteRecusado() {
        return erroDoSimulado(401, "invalid_client");
    }

    @Override
    protected ResponseDefinitionBuilder limite(String espera) {
        ResponseDefinitionBuilder resposta = erroDoSimulado(429, "too_many_requests");
        return espera == null ? resposta : resposta.withHeader("Retry-After", espera);
    }

    private static ResponseDefinitionBuilder erroDoSimulado(int status, String codigo) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json")
                .withBody("{\"code\":\"" + codigo + "\",\"message\":\"corpo-reservado\"}");
    }

    // ---- só do simulado -----------------------------------------------------------------------------------------

    @Test
    void deve_pedir_o_token_com_a_credencial_de_cliente_e_sem_authorization() {
        // prova: seção 2 · mata: credencial em cabeçalho ou na URL; id e segredo trocados
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));

        conector.fetchAccounts(acesso);

        LoggedRequest pedido = recebidos(pedidoDeToken()).get(0);
        assertThat(pedido.getUrl()).isEqualTo("/sim/v1/token");
        assertThat(pedido.containsHeader("Authorization")).isFalse();
        assertThat(pedido.getHeader("Content-Type")).startsWith("application/json");
        assertThat(pedido.getBodyAsString()).contains("\"clientId\"", "\"test-cliente\"", "\"clientSecret\"",
                "\"" + variaveis.get("FINTRACK_AGGREGATOR_CLIENT_SECRET") + "\"");
    }

    @Test
    void deve_mandar_os_cabecalhos_de_cada_rota() {
        // prova: Bearer e Accept sempre; segredo da conexão só nas rotas de /{id} · mata: segredo no POST ou ausente
        servidor.stubFor(pedidoDeInicio()
                .willReturn(inicioCriado(REFERENCIA, "test-credencial-1", "https://volta.exemplo/x", PRAZO)));
        servidor.stubFor(pedidoDeEstado().willReturn(okJson(corpoDoEstado(ConnectionStatus.ACTIVE, PRAZO))));
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(List.of(), null))));
        servidor.stubFor(pedidoDeRevogacao().willReturn(revogada()));

        conector.startConnection(
                new ConnectionRequest(UUID.randomUUID(), null, URI.create("https://volta.exemplo/x")));
        conector.fetchStatus(acesso);
        conector.fetchAccounts(acesso);
        primeiraPagina();
        conector.revoke(acesso);

        LoggedRequest inicio = recebidos(pedidoDeInicio()).get(0);
        assertThat(inicio.getHeader("Authorization")).isEqualTo("Bearer " + token);
        assertThat(inicio.containsHeader(SEGREDO_DA_CONEXAO)).isFalse();
        assertThat(inicio.getBodyAsString()).contains("\"clientReference\"", "\"returnUrl\"");
        for (MappingBuilder rota : List.of(pedidoDeEstado(), pedidoDeContas(), pedidoDePagina(null),
                pedidoDeRevogacao())) {
            LoggedRequest r = recebidos(rota).get(0);
            assertThat(r.getHeader("Authorization")).isEqualTo("Bearer " + token);
            assertThat(r.getHeader(SEGREDO_DA_CONEXAO)).isEqualTo(credencial.value());
            assertThat(r.getHeader("Accept")).contains("application/json");
        }
        assertThat(recebidos(pedidoDePagina(null)).get(0).queryParameter("since").firstValue())
                .isEqualTo(DESDE.toString());
    }

    @ParameterizedTest
    @CsvSource({"400, invalid_request", "400, invalid_cursor", "403, invalid_connection_secret", "403, outro",
        "404, outro", "401, outro", "409, consent_expired", "418, x", "200, x", "202, x"})
    void deve_tratar_como_fora_do_contrato(int status, String codigo) {
        // prova: tabela da seção 4 · mata: olhar só o status, ou só o code
        servidor.stubFor(pedidoDeContas().willReturn(erroDoSimulado(status, codigo)));

        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
    }

    @Test
    void deve_tratar_a_conexao_desconhecida_como_revogada_so_com_o_code() {
        // prova: 404 sem connection_not_found pode ser endereço errado · mata: todo 404 como revogação ou sucesso
        servidor.stubFor(pedidoDeContas().willReturn(erroDoSimulado(404, "connection_not_found")));
        servidor.stubFor(pedidoDeEstado().willReturn(erroDoSimulado(404, "connection_not_found")));
        erro(ConsentRevokedException.class, () -> conector.fetchAccounts(acesso));
        erro(ConsentRevokedException.class, () -> conector.fetchStatus(acesso));

        servidor.stubFor(pedidoDeRevogacao().willReturn(aResponse().withStatus(404)));
        erro(InvalidPayloadException.class, () -> conector.revoke(acesso));
    }

    @Test
    void deve_levar_a_espera_do_503() {
        // prova: 5xx com espera · mata: Retry-After lido só no 429
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(503).withHeader("Retry-After", "30")));

        assertThat(erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso)).retryAfter())
                .contains(Duration.ofSeconds(30));
    }

    private void iniciaCom(String handoff, String referencia) {
        servidor.stubFor(pedidoDeInicio()
                .willReturn(okJson(corpoDoInicio(referencia, "test-credencial-1", handoff)).withStatus(201)));
    }

    private ConnectionStart iniciar() {
        return conector.startConnection(
                new ConnectionRequest(UUID.randomUUID(), null, URI.create("https://volta.exemplo/x")));
    }

    @Test
    void deve_aceitar_o_handoff_de_widget() {
        // prova: os dois tipos · mata: exigir url sempre
        iniciaCom("{\"type\":\"WIDGET\",\"token\":\"test-widget\",\"expiresAt\":\"" + PRAZO + "\"}", REFERENCIA);

        assertThat(iniciar().handoff()).isEqualTo(new Handoff(Handoff.Type.WIDGET, null, "test-widget", PRAZO));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "null",
        "{\"url\":\"https://volta.exemplo/x\",\"expiresAt\":\"2027-01-15T12:00:00Z\"}",
        "{\"type\":\"POPUP\",\"url\":\"https://volta.exemplo/x\",\"expiresAt\":\"2027-01-15T12:00:00Z\"}",
        "{\"type\":\"REDIRECT\",\"token\":\"test-widget\",\"expiresAt\":\"2027-01-15T12:00:00Z\"}",
        "{\"type\":\"WIDGET\",\"url\":\"https://volta.exemplo/x\",\"expiresAt\":\"2027-01-15T12:00:00Z\"}",
        "{\"type\":\"REDIRECT\",\"url\":\"https://volta.exemplo/x\"}",
        "{\"type\":\"REDIRECT\",\"url\":\"javascript:alert(1)\",\"expiresAt\":\"2027-01-15T12:00:00Z\"}",
        "{\"type\":\"REDIRECT\",\"url\":\"/relativo\",\"expiresAt\":\"2027-01-15T12:00:00Z\"}"})
    void deve_recusar_o_handoff_fora_do_contrato(String handoff) {
        // prova: tipo desconhecido ou ausente não passa, nem endereço que não é http(s) · mata: Handoff com type nulo;
        // NPE ou IllegalArgumentException atravessando a porta; repassar javascript:
        iniciaCom(handoff, REFERENCIA);

        erro(InvalidPayloadException.class, this::iniciar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../x", "a b", "a/b"})
    void deve_recusar_o_id_de_conexao_fora_do_formato(String referencia) {
        // prova: o id vira trecho de caminho · mata: aceitar qualquer texto
        iniciaCom("{\"type\":\"WIDGET\",\"token\":\"test-widget\",\"expiresAt\":\"" + PRAZO + "\"}", referencia);

        erro(InvalidPayloadException.class, this::iniciar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"status\":\"ERROR\"}", "{\"status\":\"active\"}", "{}",
        "{\"status\":\"ACTIVE\"}", "{\"status\":\"EXPIRED\"}", "{\"status\":\"ACTIVE\",\"consentExpiresAt\":\"x\"}"})
    void deve_recusar_o_estado_fora_do_contrato(String corpo) {
        // prova: seção 3.2 · mata: estado desconhecido vira ERROR; ACTIVE sem prazo
        servidor.stubFor(pedidoDeEstado().willReturn(okJson(corpo)));

        erro(InvalidPayloadException.class, () -> conector.fetchStatus(acesso));
    }

    @Test
    void deve_aceitar_o_pendente_sem_prazo() {
        // prova: o prazo é opcional fora de ACTIVE e EXPIRED · mata: exigir sempre
        servidor.stubFor(pedidoDeEstado().willReturn(okJson("{\"status\":\"PENDING\",\"consentExpiresAt\":null}")));

        assertThat(conector.fetchStatus(acesso)).isEqualTo(new ConnectionState(ConnectionStatus.PENDING, null));
    }

    private static final String CONTA = "{\"accountId\":\"test-conta-1\",\"type\":\"checking\",\"name\":\"test\","
            + "\"currency\":\"BRL\",\"balance\":\"1.00\",\"campoNovo\":1}";

    @Test
    void deve_virar_outra_o_tipo_de_conta_desconhecido_e_ignorar_campo_novo() {
        // prova: seção 3.3 · mata: recusar o tipo novo; fail-on-unknown-properties da aplicação
        servidor.stubFor(pedidoDeContas().willReturn(
                okJson("{\"items\":[" + CONTA.replace("checking", "loan") + "],\"campoNovo\":1}")));

        assertThat(conector.fetchAccounts(acesso)).singleElement()
                .satisfies(c -> assertThat(c.type()).isEqualTo(ExternalAccount.Type.OTHER));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"accountId\":\"test-conta-1\"|\"accountId\":\"a b\"",
        "\"accountId\":\"test-conta-1\",|''",
        "\"name\":\"test\"|\"name\":\"\"",
        "\"name\":\"test\"|\"name\":7",
        "\"type\":\"checking\",|''",
        "\"currency\":\"BRL\"|\"currency\":\"brl\"",
        "\"currency\":\"BRL\"|\"currency\":\"XXX\"",
        "\"balance\":\"1.00\"|\"balance\":1.00",
        "\"balance\":\"1.00\"|\"balance\":\"1.005\"",
        "\"balance\":\"1.00\"|\"balance\":\"1,00\"",
        "\"balance\":\"1.00\"|\"lastFour\":\"12345\""})
    void deve_recusar_a_resposta_inteira_por_uma_conta_invalida(String de, String para) {
        // prova: conta que some em silêncio é pior que parar · mata: pular a conta, como se pula transação
        servidor.stubFor(pedidoDeContas()
                .willReturn(okJson("{\"items\":[" + CONTA + "," + CONTA.replace(de, para) + "]}")));

        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
    }

    @Test
    void deve_aceitar_cem_contas_e_recusar_cento_e_uma() {
        // prova: até 100 · mata: sem teto de contas
        servidor.stubFor(pedidoDeContas()
                .willReturn(okJson("{\"items\":[" + String.join(",", Collections.nCopies(100, CONTA)) + "]}")));
        assertThat(conector.fetchAccounts(acesso)).hasSize(100);
        servidor.stubFor(pedidoDeContas()
                .willReturn(okJson("{\"items\":[" + String.join(",", Collections.nCopies(101, CONTA)) + "]}")));
        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
    }

    private static final String TRANSACAO = "{\"transactionId\":\"test-t1\",\"accountId\":\"test-conta-1\","
            + "\"status\":\"posted\",\"amount\":\"-10.00\",\"currency\":\"BRL\","
            + "\"bookedAt\":\"2026-01-10T15:00:00+05:45\",\"description\":\"test\",\"campoNovo\":1}";

    private TransactionPage paginaCom(String... itens) {
        servidor.stubFor(pedidoDePagina(null)
                .willReturn(okJson("{\"items\":[" + String.join(",", itens) + "],\"nextCursor\":null}")));
        return primeiraPagina();
    }

    @Test
    void deve_ler_o_instante_com_deslocamento() {
        // prova: RFC 3339 com deslocamento · mata: descartar o deslocamento
        TransactionPage pagina = paginaCom(TRANSACAO);

        assertThat(pagina.next()).isNull();
        assertThat(pagina.items()).singleElement()
                .satisfies(t -> assertThat(t.bookedAt()).isEqualTo(Instant.parse("2026-01-10T09:15:00Z")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"amount\":\"-10.00\"|\"amount\":\"0.00\"",
        "\"amount\":\"-10.00\"|\"amount\":-10.00",
        "\"amount\":\"-10.00\"|\"amount\":\"1e3\"",
        "\"amount\":\"-10.00\"|\"amount\":\"+10\"",
        "\"amount\":\"-10.00\"|\"amount\":\" 10\"",
        "\"amount\":\"-10.00\"|\"amount\":\"1234567890123456\"",
        "\"amount\":\"-10.00\"|\"amount\":\"1.00001\"",
        "\"amount\":\"-10.00\",|''",
        "\"transactionId\":\"test-t1\"|\"transactionId\":\"a b\"",
        "\"accountId\":\"test-conta-1\",|''",
        "\"status\":\"posted\"|\"status\":\"POSTED\"",
        "\"currency\":\"BRL\"|\"currency\":\"ZZZ\"",
        "\"currency\":\"BRL\"|\"currency\":\"JPY\",\"merchantName\":\"\"",
        "2026-01-10T15:00:00+05:45|2026-01-10",
        "\"description\":\"test\"|\"description\":\"\"",
        "\"description\":\"test\"|\"description\":null"})
    void deve_pular_e_contar_o_item_invalido(String de, String para) {
        // prova: um item ruim não derruba a página · mata: exceção para a página inteira; pular sem contar
        String ruim = TRANSACAO.replace(de, para);
        assertThat(ruim).isNotEqualTo(TRANSACAO);

        TransactionPage pagina = paginaCom(ruim, TRANSACAO, "7", "null");

        assertThat(pagina.items()).extracting(ExternalTransaction::externalId).containsExactly("test-t1");
        assertThat(pagina.skipped()).isEqualTo(3);
    }

    @Test
    void deve_limitar_os_textos_em_cem_caracteres() {
        // prova: descrição e estabelecimento de 1 a 100 · mata: sem limite; limite de 99
        String cem = "a".repeat(100);
        TransactionPage pagina = paginaCom(TRANSACAO.replace("\"description\":\"test\"",
                "\"description\":\"" + cem + "\",\"merchantName\":\"" + cem + "\""),
                TRANSACAO.replace("\"description\":\"test\"", "\"description\":\"" + cem + "a\""),
                TRANSACAO.replace("\"description\":\"test\"",
                        "\"description\":\"test\",\"merchantName\":\"" + cem + "a\""));

        assertThat(pagina.items()).hasSize(1);
        assertThat(pagina.items().get(0).amount()).isEqualTo(Money.of("10.00", "BRL"));
        assertThat(pagina.skipped()).isEqualTo(2);
    }

    @Test
    void deve_recusar_resposta_de_token_fora_do_contrato() {
        // prova: seção 2 · mata: usar token vazio; expiresIn zero aceito
        for (String corpo : List.of("{}", "{\"accessToken\":\"\",\"tokenType\":\"Bearer\",\"expiresIn\":3600}",
                "{\"accessToken\":\"x\",\"tokenType\":\"mac\",\"expiresIn\":3600}",
                "{\"accessToken\":\"x\",\"tokenType\":\"Bearer\",\"expiresIn\":0}", "{")) {
            servidor.stubFor(pedidoDeToken().willReturn(okJson(corpo)));
            abrir();
            erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
        }
        assertThat(recebidos(pedidoDeContas())).isEmpty();
    }

    @Test
    void deve_desistir_da_vez_em_dez_segundos_sem_fazer_o_pedido() throws Exception {
        // prova: o confronto; a espera pela vez tem prazo próprio, ainda que o pedido em curso demore mais (o limite
        // e a troca somam 20 s) · mata: trava sem prazo
        UmPorVez vez = new UmPorVez();
        CountDownLatch dentro = new CountDownLatch(1);
        CountDownLatch solta = new CountDownLatch(1);
        Thread primeira = Thread.ofPlatform().start(() -> vez.obter(Optional::empty, () -> {
            dentro.countDown();
            try {
                return solta.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }));
        try {
            assertThat(dentro.await(5, TimeUnit.SECONDS)).isTrue();
            AtomicBoolean pediu = new AtomicBoolean();
            long inicio = System.nanoTime();

            Throwable lancado = catchThrowable(() -> vez.obter(Optional::empty, () -> pediu.getAndSet(true)));

            assertThat(Duration.ofNanos(System.nanoTime() - inicio))
                    .isBetween(Duration.ofMillis(9_000), Duration.ofMillis(12_500));
            assertThat(lancado).isNotNull();
            assertThat(pediu).isFalse();
        } finally {
            solta.countDown();
            primeira.join(Duration.ofSeconds(5));
        }
    }

    @Test
    void deve_nao_deixar_a_referencia_gravada_mudar_o_caminho() {
        // prova: referência vinda do banco não escapa do recurso · mata: concatenar sem conferir
        ConnectionAccess torta = new ConnectionAccess("../token", credencial);

        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(torta));
        // nada sai, nem o pedido do token: o 404 de um caminho desviado também viraria payload inválido
        assertThat(servidor.getAllServeEvents()).isEmpty();
    }
}
