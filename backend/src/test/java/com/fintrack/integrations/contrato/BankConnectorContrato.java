package com.fintrack.integrations.contrato;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.BankConnectorException;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.ConnectionRequest;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ConnectionState;
import com.fintrack.integrations.domain.port.ConsentExpiredException;
import com.fintrack.integrations.domain.port.ConsentRevokedException;
import com.fintrack.integrations.domain.port.Cursor;
import com.fintrack.integrations.domain.port.ExternalAccount;
import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.Handoff;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.TestClock;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * M-0060, Fase 3 seção 3.5: o que todo {@link BankConnector} cumpre, contra um servidor de mentira. Só conhece as
 * portas. O adaptador diz como o provedor dele monta cada cenário; método abstrato sem montagem não compila.
 */
@Tag("contrato")
public abstract class BankConnectorContrato {

    protected static final String REFERENCIA = "test-conexao-1";
    protected static final Instant PRAZO = Instant.parse("2027-01-15T12:00:00Z");
    protected static final Instant DESDE = Instant.parse("2026-01-01T03:00:00Z");
    private static final int TETO = 5 * 1024 * 1024;

    @RegisterExtension
    protected static WireMockExtension servidor =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @RegisterExtension
    static WireMockExtension outroServidor =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    /** Conta já no modelo da casa: dívida de cartão é saldo negativo. */
    public record Conta(String id, ExternalAccount.Type tipo, String nome, String finalDaConta, String moeda,
            String saldo) {
    }

    /** Transação com o valor na convenção da casa: negativo é saída. */
    public record Item(String id, String conta, boolean pendente, String valor, String moeda, Instant quando,
            String descricao, String estabelecimento) {
    }

    protected final TestClock relogio = new TestClock();
    protected Map<String, Object> variaveis;
    private AnnotationConfigApplicationContext contexto;
    protected BankConnector conector;
    protected ConnectionCredential credencial;
    protected ConnectionAccess acesso;
    protected String token;

    // ---- o que cada adaptador diz -------------------------------------------------------------------------------

    protected abstract String provedor();

    protected abstract MappingBuilder pedidoDeToken();

    protected abstract String corpoDoToken(String accessToken);

    /** O mesmo pedido, agora exigindo este token de cliente. */
    protected abstract MappingBuilder comToken(MappingBuilder pedido, String accessToken);

    protected abstract MappingBuilder pedidoDeInicio();

    protected abstract ResponseDefinitionBuilder inicioCriado(String referencia, String credencialDaConexao,
            String endereco, Instant expira);

    protected abstract MappingBuilder pedidoDeEstado();

    protected abstract String corpoDoEstado(ConnectionStatus estado, Instant prazo);

    protected abstract MappingBuilder pedidoDeContas();

    protected abstract String corpoDeContas(List<Conta> contas);

    /** {@code cursor} nulo é a primeira página. */
    protected abstract MappingBuilder pedidoDePagina(String cursor);

    protected abstract String corpoDePagina(List<Item> itens, String proximo);

    protected abstract MappingBuilder pedidoDeRevogacao();

    protected abstract ResponseDefinitionBuilder revogada();

    protected abstract ResponseDefinitionBuilder revogacaoRepetida();

    protected abstract ResponseDefinitionBuilder consentimentoExpirado();

    protected abstract ResponseDefinitionBuilder consentimentoRevogado();

    protected abstract ResponseDefinitionBuilder tokenRecusado();

    protected abstract ResponseDefinitionBuilder clienteRecusado();

    /** 429 com o texto de espera dado; nulo é sem o cabeçalho. */
    protected abstract ResponseDefinitionBuilder limite(String espera);

    // ---- preparo ------------------------------------------------------------------------------------------------

    @BeforeEach
    void preparar() {
        token = "exemplo-token-" + UUID.randomUUID();
        credencial = new ConnectionCredential(AgregadorDeTeste.segredo());
        acesso = new ConnectionAccess(REFERENCIA, credencial);
        servidor.stubFor(pedidoDeToken().willReturn(okJson(corpoDoToken(token))));
        variaveis = AgregadorDeTeste.variaveis(provedor(), servidor.baseUrl());
        abrir();
    }

    protected void abrir() {
        fechar();
        contexto = AgregadorDeTeste.abrir(variaveis, relogio);
        conector = contexto.getBean(BankConnector.class);
    }

    @AfterEach
    void fechar() {
        if (contexto != null) {
            contexto.close();
            contexto = null;
        }
    }

    protected TransactionPage primeiraPagina() {
        return conector.fetchTransactions(acesso, DESDE, null);
    }

    protected List<LoggedRequest> recebidos(MappingBuilder pedido) {
        return servidor.findRequestsMatching(pedido.willReturn(ok()).build().getRequest()).getRequests();
    }

    protected static <T extends BankConnectorException> T erro(Class<T> tipo, ThrowingCallable chamada) {
        Throwable lancado = catchThrowable(chamada);
        assertThat(lancado).isInstanceOf(tipo).hasNoCause();
        assertThat(lancado.getSuppressed()).isEmpty();
        return tipo.cast(lancado);
    }

    protected static Item item(String id, String valor) {
        return new Item(id, "test-conta-1", false, valor, "BRL", Instant.parse("2026-01-10T15:00:00Z"),
                "test compra", null);
    }

    // ---- conexão ------------------------------------------------------------------------------------------------

    @Test
    void deve_comecar_a_conexao_e_devolver_o_handoff() {
        // prova: referência, credencial e handoff chegam à porta · mata: descartar a credencial; trocar url por token
        servidor.stubFor(pedidoDeInicio()
                .willReturn(inicioCriado(REFERENCIA, "test-credencial-1", "https://volta.exemplo/x", PRAZO)));

        ConnectionStart inicio = conector.startConnection(
                new ConnectionRequest(UUID.randomUUID(), null, URI.create("https://volta.exemplo/x")));

        assertThat(conector.provider().value()).isEqualTo(provedor());
        assertThat(inicio.providerRef()).isEqualTo(REFERENCIA);
        assertThat(inicio.credential().value()).isEqualTo("test-credencial-1");
        assertThat(inicio.handoff()).isEqualTo(
                new Handoff(Handoff.Type.REDIRECT, URI.create("https://volta.exemplo/x"), null, PRAZO));
    }

    @Test
    void deve_mandar_o_nosso_id_em_cada_pedido_de_conexao() {
        // prova: repetir o pedido não cria outra conexão, porque vai o nosso id · mata: id sorteado pelo adaptador
        UUID nosso = UUID.randomUUID();
        servidor.stubFor(pedidoDeInicio()
                .willReturn(inicioCriado(REFERENCIA, "test-credencial-1", "https://volta.exemplo/x", PRAZO)));
        ConnectionRequest pedido =
                new ConnectionRequest(nosso, UUID.randomUUID(), URI.create("https://volta.exemplo/x"));

        assertThat(conector.startConnection(pedido).providerRef())
                .isEqualTo(conector.startConnection(pedido).providerRef());

        assertThat(recebidos(pedidoDeInicio())).hasSize(2)
                .allSatisfy(r -> assertThat(r.getBodyAsString()).contains(nosso.toString()));
    }

    @ParameterizedTest
    @EnumSource(value = ConnectionStatus.class, names = {"PENDING", "ACTIVE", "EXPIRED", "REVOKED"})
    void deve_dizer_o_estado_e_o_prazo(ConnectionStatus estado) {
        // prova: cada estado do provedor vira o da casa, sem exceção · mata: expirado ou revogado como erro
        servidor.stubFor(pedidoDeEstado().willReturn(okJson(corpoDoEstado(estado, PRAZO))));

        assertThat(conector.fetchStatus(acesso)).isEqualTo(new ConnectionState(estado, PRAZO));
    }

    @Test
    void deve_tratar_como_sucesso_a_revogacao_repetida() {
        // prova: revogar duas vezes não falha · mata: erro na segunda
        servidor.stubFor(pedidoDeRevogacao().inScenario("revogar").whenScenarioStateIs("Started")
                .willReturn(revogada()).willSetStateTo("foi"));
        servidor.stubFor(pedidoDeRevogacao().inScenario("revogar").whenScenarioStateIs("foi")
                .willReturn(revogacaoRepetida()));

        conector.revoke(acesso);
        conector.revoke(acesso);

        assertThat(recebidos(pedidoDeRevogacao())).hasSize(2);
    }

    // ---- contas -------------------------------------------------------------------------------------------------

    @Test
    void deve_normalizar_as_contas() {
        // prova: tipo, moeda, final, saldo opcional e dívida negativa · mata: sinal do cartão; saldo ausente vira zero
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of(
                new Conta("test-conta-1", ExternalAccount.Type.CHECKING, "test corrente", "1234", "BRL", "-20.10"),
                new Conta("test-conta-2", ExternalAccount.Type.CREDIT_CARD, "test cartao", "9876", "BRL", "-350.00"),
                new Conta("test-conta-3", ExternalAccount.Type.SAVINGS, "test poupanca", null, "USD", null),
                new Conta("test-conta-4", ExternalAccount.Type.INVESTMENT, "test fundo", null, "JPY", "1000"),
                new Conta("test-conta-5", ExternalAccount.Type.CREDIT_CARD, "test credor", null, "BRL", "15.00"),
                new Conta("test-conta-6", ExternalAccount.Type.OTHER, "test outra", null, "BRL", "0.00"))))));

        List<ExternalAccount> contas = conector.fetchAccounts(acesso);

        assertThat(contas).extracting(ExternalAccount::externalId, ExternalAccount::type, ExternalAccount::lastFour,
                c -> c.currency().code(), ExternalAccount::balance).containsExactly(
                        org.assertj.core.groups.Tuple.tuple("test-conta-1", ExternalAccount.Type.CHECKING, "1234",
                                "BRL", Money.of("-20.10", "BRL")),
                        org.assertj.core.groups.Tuple.tuple("test-conta-2", ExternalAccount.Type.CREDIT_CARD, "9876",
                                "BRL", Money.of("-350.00", "BRL")),
                        org.assertj.core.groups.Tuple.tuple("test-conta-3", ExternalAccount.Type.SAVINGS, null, "USD",
                                null),
                        org.assertj.core.groups.Tuple.tuple("test-conta-4", ExternalAccount.Type.INVESTMENT, null,
                                "JPY", Money.of("1000", "JPY")),
                        org.assertj.core.groups.Tuple.tuple("test-conta-5", ExternalAccount.Type.CREDIT_CARD, null,
                                "BRL", Money.of("15.00", "BRL")),
                        org.assertj.core.groups.Tuple.tuple("test-conta-6", ExternalAccount.Type.OTHER, null, "BRL",
                                Money.of("0.00", "BRL")));
        assertThat(contas.get(0).name()).isEqualTo("test corrente");
    }

    // ---- transações ---------------------------------------------------------------------------------------------

    @Test
    void deve_trazer_duas_paginas_normalizadas_numa_lista() {
        // prova: paginação, sinal virando direção, valor exato · mata: valor por double; sinal mantido; parar na 1ª
        String cursor = "test+a/b= &c";
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(List.of(
                item("test-t1", "-1234.50"),
                new Item("test-t2", "test-conta-2", true, "90071992547409.93", "BRL",
                        Instant.parse("2026-01-11T00:00:00Z"), "test salario", "test loja")), cursor))));
        servidor.stubFor(pedidoDePagina(cursor).willReturn(okJson(corpoDePagina(List.of(
                item("test-t3", "10.5000"), item("test-t4", "-0.1")), null))));

        TransactionPage primeira = primeiraPagina();
        assertThat(primeira.next()).isNotNull();
        TransactionPage segunda = conector.fetchTransactions(acesso, DESDE, primeira.next());

        assertThat(segunda.next()).isNull();
        assertThat(primeira.skipped() + segunda.skipped()).isZero();
        List<ExternalTransaction> todas = new ArrayList<>(primeira.items());
        todas.addAll(segunda.items());
        assertThat(todas).extracting(ExternalTransaction::externalId, ExternalTransaction::direction,
                t -> t.amount().amount().toPlainString()).containsExactly(
                        org.assertj.core.groups.Tuple.tuple("test-t1", ExternalTransaction.Direction.DEBIT, "1234.50"),
                        org.assertj.core.groups.Tuple.tuple("test-t2", ExternalTransaction.Direction.CREDIT,
                                "90071992547409.93"),
                        org.assertj.core.groups.Tuple.tuple("test-t3", ExternalTransaction.Direction.CREDIT, "10.50"),
                        org.assertj.core.groups.Tuple.tuple("test-t4", ExternalTransaction.Direction.DEBIT, "0.10"));
        assertThat(todas.get(1)).isEqualTo(new ExternalTransaction("test-t2", "test-conta-2",
                Money.of("90071992547409.93", "BRL"), ExternalTransaction.Direction.CREDIT,
                ExternalTransaction.Status.PENDING, Instant.parse("2026-01-11T00:00:00Z"), "test salario",
                "test loja"));
        assertThat(todas.get(0).status()).isEqualTo(ExternalTransaction.Status.POSTED);
        assertThat(todas.get(0).merchantName()).isNull();
    }

    @Test
    void deve_seguir_depois_de_pagina_vazia_com_proximo() {
        // prova: página vazia não é a última · mata: parar quando a lista vem vazia
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(List.of(), "test-c1"))));

        TransactionPage pagina = primeiraPagina();

        assertThat(pagina.items()).isEmpty();
        assertThat(pagina.next()).isNotNull();
    }

    @Test
    void deve_recusar_o_cursor_repetido() {
        // prova: o provedor não prende a sincronização em círculo · mata: não comparar o próximo com o enviado
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(List.of(), "test-c1"))));
        servidor.stubFor(pedidoDePagina("test-c1").willReturn(okJson(corpoDePagina(List.of(), "test-c1"))));
        Cursor proximo = primeiraPagina().next();

        erro(InvalidPayloadException.class, () -> conector.fetchTransactions(acesso, DESDE, proximo));
    }

    @Test
    void deve_manter_o_id_quando_a_pendente_vira_efetivada() {
        // prova: mesma transação, outro estado · mata: id derivado do estado ou da posição
        Item pendente = new Item("test-t1", "test-conta-1", true, "-9.00", "BRL",
                Instant.parse("2026-01-10T15:00:00Z"), "test compra", null);
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(List.of(pendente), null))));
        ExternalTransaction antes = primeiraPagina().items().get(0);
        servidor.stubFor(pedidoDePagina(null)
                .willReturn(okJson(corpoDePagina(List.of(item("test-t1", "-9.00")), null))));
        ExternalTransaction depois = primeiraPagina().items().get(0);

        assertThat(antes.status()).isEqualTo(ExternalTransaction.Status.PENDING);
        assertThat(depois.status()).isEqualTo(ExternalTransaction.Status.POSTED);
        assertThat(depois.externalId()).isEqualTo(antes.externalId());
    }

    @Test
    void deve_pular_e_contar_o_valor_com_casa_a_mais() {
        // prova: nunca arredonda · mata: HALF_EVEN no adaptador; pular sem contar
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(
                List.of(item("test-t1", "-10.505"), item("test-t2", "-10.50")), null))));

        TransactionPage pagina = primeiraPagina();

        assertThat(pagina.items()).extracting(ExternalTransaction::externalId).containsExactly("test-t2");
        assertThat(pagina.skipped()).isEqualTo(1);
    }

    // ---- falhas -------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = Fault.class)
    void deve_dizer_indisponivel_quando_a_conexao_cai(Fault falha) {
        // prova: falha de rede é um dos quatro erros · mata: IOException atravessando a porta; corpo cortado aceito
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withFault(falha)));

        erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));
    }

    @Test
    void deve_dizer_indisponivel_quando_ninguem_atende() throws IOException {
        // prova: conexão recusada · mata: exceção do cliente HTTP atravessando a porta
        int porta;
        try (ServerSocket livre = new ServerSocket(0)) {
            porta = livre.getLocalPort();
        }
        variaveis.put("FINTRACK_AGGREGATOR_BASE_URL", "http://localhost:" + porta);
        abrir();

        erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));
    }

    @Tag("lento")
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deve_desistir_em_dez_segundos_no_total(boolean gotejada) {
        // prova: o prazo é da resposta inteira, não do cabeçalho nem entre bytes · mata: HttpRequest.timeout sozinho;
        // prazo de leitura; sem prazo
        ResponseDefinitionBuilder lenta = okJson(corpoDeContas(List.of()));
        servidor.stubFor(pedidoDeContas()
                .willReturn(gotejada ? lenta.withChunkedDribbleDelay(20, 30_000) : lenta.withFixedDelay(14_000)));
        long inicio = System.nanoTime();

        erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));

        assertThat(Duration.ofNanos(System.nanoTime() - inicio))
                .isBetween(Duration.ofMillis(9_000), Duration.ofMillis(12_500));
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 504, 599})
    void deve_dizer_indisponivel_no_5xx_mesmo_sem_json(int status) {
        // prova: 5xx é do provedor · mata: ler o corpo antes do status; só 500
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(status).withBody("<html>fora</html>")));

        erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"7, 7", "3600, 3600", "-, -", "-5, -", "amanha, -", "1.5, -", "'', -",
            "'Wed, 21 Oct 2026 07:28:00 GMT', -", "3601, 3600", "86400, 3600", "999999999999999999999999, 3600"})
    void deve_levar_a_espera_do_429_sem_negativa_nem_enorme(String cabecalho, Long segundos) {
        // prova: a espera pedida chega, limitada a 1 h · mata: repassar o negativo; NumberFormatException; sem teto
        servidor.stubFor(pedidoDeContas().willReturn(limite(cabecalho)));

        ProviderUnavailableException e =
                erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));

        assertThat(e.retryAfter()).isEqualTo(java.util.Optional.ofNullable(segundos).map(Duration::ofSeconds));
    }

    @Test
    void deve_distinguir_consentimento_vencido_de_revogado() {
        // prova: cada um é um erro da porta · mata: os dois como o mesmo; como indisponível
        servidor.stubFor(pedidoDeContas().willReturn(consentimentoExpirado()));
        servidor.stubFor(pedidoDePagina(null).willReturn(consentimentoRevogado()));

        erro(ConsentExpiredException.class, () -> conector.fetchAccounts(acesso));
        erro(ConsentRevokedException.class, this::primeiraPagina);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"items\":[", "<html></html>", "", "null", "[]", "{}", "{\"items\":{}}"})
    void deve_recusar_resposta_quebrada(String corpo) {
        // prova: corpo que não cumpre o contrato · mata: lista vazia no lugar do erro; exceção do parser
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpo)));
        servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpo)));

        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
        erro(InvalidPayloadException.class, this::primeiraPagina);
    }

    /** Resposta válida com um campo a mais que a leva ao tamanho pedido. */
    private String contasComTamanho(int bytes) {
        String corpo = corpoDeContas(List.of());
        String inicio = "{\"zzPreenchimento\":\"";
        String fim = "\"," + corpo.substring(1);
        return inicio + "a".repeat(bytes - inicio.length() - fim.getBytes(StandardCharsets.UTF_8).length) + fim;
    }

    @Test
    void deve_aceitar_a_resposta_de_exatamente_cinco_mebibytes() {
        // prova: o teto é 5 MiB · mata: teto de 5 MB decimais; >= no lugar de >
        servidor.stubFor(pedidoDeContas().willReturn(okJson(contasComTamanho(TETO))));

        assertThat(conector.fetchAccounts(acesso)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deve_recusar_a_resposta_acima_do_teto_com_ou_sem_content_length(boolean emPedacos) {
        // prova: um byte a mais, anunciado ou não · mata: conferir só o Content-Length; sem teto
        ResponseDefinitionBuilder grande = okJson(contasComTamanho(TETO + 1));
        servidor.stubFor(pedidoDeContas()
                .willReturn(emPedacos ? grande.withChunkedDribbleDelay(8, 100) : grande));

        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
    }

    @Test
    void deve_recusar_a_resposta_comprimida_que_passa_do_teto_ao_abrir() throws IOException {
        // prova: comprimida não fura o teto · mata: descomprimir sem contar o que sai
        ByteArrayOutputStream comprimido = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(comprimido)) {
            gzip.write(contasComTamanho(4 * TETO).getBytes(StandardCharsets.UTF_8));
        }
        assertThat(comprimido.size()).isLessThan(TETO);
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withHeader("Content-Encoding", "gzip")
                .withBody(comprimido.toByteArray())));

        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 307, 308})
    void deve_recusar_o_redirecionamento_sem_segui_lo(int status) {
        // prova: nem o token nem o segredo de cliente vão a outro host · mata: followRedirects ligado
        outroServidor.stubFor(com.github.tomakehurst.wiremock.client.WireMock.any(
                com.github.tomakehurst.wiremock.client.WireMock.anyUrl()).willReturn(okJson(corpoDoToken(token))));
        servidor.stubFor(pedidoDeContas()
                .willReturn(aResponse().withStatus(status).withHeader("Location", outroServidor.baseUrl() + "/x")));
        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));
        servidor.stubFor(pedidoDeToken()
                .willReturn(aResponse().withStatus(status).withHeader("Location", outroServidor.baseUrl() + "/t")));
        abrir();
        erro(InvalidPayloadException.class, () -> conector.fetchAccounts(acesso));

        assertThat(outroServidor.getAllServeEvents()).isEmpty();
    }

    // ---- token de cliente ---------------------------------------------------------------------------------------

    @Test
    void deve_guardar_o_token_ate_vencer() {
        // prova: um token serve às chamadas, e o vencido é trocado antes de ir · mata: token por chamada; nunca vencer
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));

        conector.fetchAccounts(acesso);
        conector.fetchAccounts(acesso);
        assertThat(recebidos(pedidoDeToken())).hasSize(1);

        relogio.avancar(Duration.ofSeconds(3601));
        conector.fetchAccounts(acesso);
        assertThat(recebidos(pedidoDeToken())).hasSize(2);
        assertThat(recebidos(pedidoDeContas())).hasSize(3);
    }

    @Test
    void deve_renovar_uma_vez_quando_o_token_e_recusado() {
        // prova: 401 renova e repete · mata: repetir com o mesmo token; não repetir
        String novo = token + "-novo";
        servidor.stubFor(pedidoDeToken().inScenario("token").whenScenarioStateIs("Started")
                .willReturn(okJson(corpoDoToken(token))).willSetStateTo("renovado"));
        servidor.stubFor(pedidoDeToken().inScenario("token").whenScenarioStateIs("renovado")
                .willReturn(okJson(corpoDoToken(novo))));
        servidor.stubFor(comToken(pedidoDeContas(), token).willReturn(tokenRecusado()));
        servidor.stubFor(comToken(pedidoDeContas(), novo).willReturn(okJson(corpoDeContas(List.of()))));

        assertThat(conector.fetchAccounts(acesso)).isEmpty();

        assertThat(recebidos(pedidoDeToken())).hasSize(2);
        assertThat(recebidos(pedidoDeContas())).hasSize(2);
    }

    @Test
    void deve_desistir_no_segundo_token_recusado() {
        // prova: uma repetição só · mata: laço de renovação
        servidor.stubFor(pedidoDeContas().willReturn(tokenRecusado()));

        erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));

        assertThat(recebidos(pedidoDeContas())).hasSize(2);
        assertThat(recebidos(pedidoDeToken())).hasSize(2);
    }

    @Test
    void deve_dizer_indisponivel_quando_a_credencial_de_cliente_e_recusada() {
        // prova: o conserto é na configuração · mata: tratar como payload inválido; insistir no /token
        servidor.stubFor(pedidoDeToken().willReturn(clienteRecusado()));

        erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));

        assertThat(recebidos(pedidoDeToken())).hasSize(1);
        assertThat(recebidos(pedidoDeContas())).isEmpty();
    }

    @Test
    void deve_pedir_um_token_so_para_varias_threads_no_comeco_e_na_renovacao() throws Exception {
        // prova: uma renovação para todas · mata: sem trava; cada thread renova o que outra já renovou
        String novo = token + "-novo";
        servidor.stubFor(pedidoDeToken().inScenario("token").whenScenarioStateIs("Started")
                .willReturn(okJson(corpoDoToken(token)).withFixedDelay(300)).willSetStateTo("renovado"));
        servidor.stubFor(pedidoDeToken().inScenario("token").whenScenarioStateIs("renovado")
                .willReturn(okJson(corpoDoToken(novo)).withFixedDelay(300)));
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));
        emParalelo(4);
        assertThat(recebidos(pedidoDeToken())).hasSize(1);

        // o primeiro token passa a ser recusado, com os quatro pedidos já no ar
        servidor.stubFor(comToken(pedidoDeContas(), token).willReturn(tokenRecusado().withFixedDelay(500)));
        servidor.stubFor(comToken(pedidoDeContas(), novo).willReturn(okJson(corpoDeContas(List.of()))));
        emParalelo(4);

        assertThat(recebidos(pedidoDeToken())).hasSize(2);
    }

    @Tag("lento")
    @Test
    void deve_nao_enfileirar_as_chamadas_atras_do_token_pendurado() throws Exception {
        // prova: o confronto; a espera por outro pedido de token tem prazo: no pior caso, 10 s pela vez e 10 s da
        // própria troca · mata: trava sem prazo, em que a enésima chamada espera n vezes o prazo
        servidor.stubFor(pedidoDeToken().willReturn(okJson(corpoDoToken(token)).withFixedDelay(14_000)));
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<Duration>> feitas = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                feitas.add(pool.submit(() -> {
                    long inicio = System.nanoTime();
                    erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));
                    return Duration.ofNanos(System.nanoTime() - inicio);
                }));
            }
            for (Future<Duration> feita : feitas) {
                assertThat(feita.get(60, TimeUnit.SECONDS)).isLessThan(Duration.ofSeconds(25));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deve_repassar_a_falha_do_token_so_a_quem_ja_esperava() throws Exception {
        // prova: o confronto; quem esperava sai sem pedir de novo, e quem chega depois tenta · mata: cada um faz a sua
        // tentativa; a falha antiga derruba todo pedido seguinte
        servidor.stubFor(pedidoDeToken().willReturn(aResponse().withStatus(500).withFixedDelay(2_000)));
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            CyclicBarrier largada = new CyclicBarrier(5);
            List<Future<Throwable>> feitas = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                feitas.add(pool.submit(() -> {
                    largada.await();
                    return catchThrowable(() -> conector.fetchAccounts(acesso));
                }));
            }
            for (Future<Throwable> feita : feitas) {
                assertThat(feita.get(30, TimeUnit.SECONDS)).isInstanceOf(ProviderUnavailableException.class)
                        .hasNoCause();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(recebidos(pedidoDeToken())).hasSize(1);

        servidor.stubFor(pedidoDeToken().willReturn(okJson(corpoDoToken(token))));
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));

        assertThat(conector.fetchAccounts(acesso)).isEmpty();
        assertThat(recebidos(pedidoDeToken())).hasSize(2);
    }

    // ---- interrupção --------------------------------------------------------------------------------------------

    /** Chama já interrompida: a thread tem de sair com o erro da porta e a marca de volta. */
    private void chamarInterrompida(int vezes) {
        for (int i = 0; i < vezes; i++) {
            Thread.currentThread().interrupt();
            Throwable lancado = catchThrowable(() -> conector.fetchAccounts(acesso));
            assertThat(Thread.interrupted()).as("marca de interrupção na chamada %d", i).isTrue();
            assertThat(lancado).isInstanceOf(ProviderUnavailableException.class).hasNoCause();
        }
    }

    /** Interrompe com o pedido já no provedor: o que se abandona é a troca, e não a vez no limite. */
    private void interromperNoAr(int vezes) throws InterruptedException {
        for (int i = 0; i < vezes; i++) {
            int antes = recebidos(pedidoDeContas()).size();
            List<Throwable> erros = new CopyOnWriteArrayList<>();
            List<Boolean> marcas = new CopyOnWriteArrayList<>();
            Thread chamada = Thread.ofPlatform().start(() -> {
                erros.add(catchThrowable(() -> conector.fetchAccounts(acesso)));
                marcas.add(Thread.currentThread().isInterrupted());
            });
            await().atMost(Duration.ofSeconds(5)).pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(10))
                    .until(() -> recebidos(pedidoDeContas()).size() > antes);

            chamada.interrupt();

            assertThat(chamada.join(Duration.ofSeconds(2))).as("chamada %d solta", i).isTrue();
            assertThat(marcas).containsExactly(true);
            assertThat(erros).singleElement().isInstanceOf(ProviderUnavailableException.class);
        }
    }

    @Test
    void deve_religar_a_interrupcao_sem_contar_no_circuito() throws InterruptedException {
        // prova: o confronto; quem desistiu fomos nós, na troca e na vez do limite · mata: interrupção contada como
        // falha; marca engolida
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));
        conector.fetchAccounts(acesso);
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of())).withFixedDelay(5_000)));

        interromperNoAr(22);
        chamarInterrompida(25);

        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));
        assertThat(conector.fetchAccounts(acesso)).isEmpty();
    }

    @Test
    void deve_devolver_a_permissao_da_meia_abertura_na_recusa_local() {
        // prova: o confronto; recusa nossa não gasta as chamadas de prova · mata: permissão presa na meia-abertura
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(500)));
        chamarContas(20);
        relogio.avancar(Duration.ofSeconds(61));
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of())).withFixedDelay(300)));

        chamarInterrompida(15);

        assertThat(conector.fetchAccounts(acesso)).isEmpty();
    }

    @Test
    void deve_soltar_quem_espera_o_token_quando_a_thread_e_interrompida() throws Exception {
        // prova: o confronto; a espera pela vez é interrompível · mata: espera surda; marca engolida; a desistência
        // contada no circuito
        servidor.stubFor(pedidoDeToken().willReturn(okJson(corpoDoToken(token)).withFixedDelay(6_000)));
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> primeira = pool.submit(() -> conector.fetchAccounts(acesso));
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(recebidos(pedidoDeToken())).hasSize(1));
            List<Throwable> erros = new CopyOnWriteArrayList<>();
            List<Boolean> marcas = new CopyOnWriteArrayList<>();
            List<Thread> esperando = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                esperando.add(Thread.ofPlatform().start(() -> {
                    erros.add(catchThrowable(() -> conector.fetchAccounts(acesso)));
                    marcas.add(Thread.currentThread().isInterrupted());
                }));
            }
            await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(esperando)
                    .allMatch(t -> t.getState() == Thread.State.TIMED_WAITING));

            esperando.forEach(Thread::interrupt);

            for (Thread thread : esperando) {
                assertThat(thread.join(Duration.ofSeconds(2))).isTrue();
            }
            assertThat(erros).hasSize(25)
                    .allSatisfy(e -> assertThat(e).isInstanceOf(ProviderUnavailableException.class).hasNoCause());
            assertThat(marcas).hasSize(25).containsOnly(true);
            primeira.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(conector.fetchAccounts(acesso)).isEmpty();
        assertThat(recebidos(pedidoDeToken())).hasSize(1);
    }

    private void emParalelo(int threads) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier largada = new CyclicBarrier(threads);
            List<Future<?>> feitas = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                feitas.add(pool.submit(() -> {
                    largada.await();
                    return conector.fetchAccounts(acesso);
                }));
            }
            for (Future<?> feita : feitas) {
                feita.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- circuit breaker ----------------------------------------------------------------------------------------

    private void chamarContas(int vezes) {
        for (int i = 0; i < vezes; i++) {
            catchThrowable(() -> conector.fetchAccounts(acesso));
        }
    }

    @Test
    void deve_abrir_na_vigesima_falha_e_nao_chamar_o_provedor() {
        // prova: janela de 20; aberto vira indisponível, com espera · mata: janela padrão de 100; abrir antes de 20;
        // exceção do Resilience4j atravessando a porta
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(500)));
        chamarContas(20);
        assertThat(recebidos(pedidoDeContas())).hasSize(20);

        ProviderUnavailableException e =
                erro(ProviderUnavailableException.class, () -> conector.fetchAccounts(acesso));
        erro(ProviderUnavailableException.class, this::primeiraPagina);

        assertThat(e.retryAfter()).hasValueSatisfying(
                espera -> assertThat(espera).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(60)));
        assertThat(recebidos(pedidoDeContas())).hasSize(20);
        assertThat(recebidos(pedidoDePagina(null))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"10, true", "9, false"})
    void deve_abrir_com_metade_de_falhas(int falhas, boolean abre) {
        // prova: limiar de 50% · mata: 100%; qualquer falha abre
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));
        chamarContas(20 - falhas);
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(503)));
        chamarContas(falhas);

        chamarContas(1);

        assertThat(recebidos(pedidoDeContas())).hasSize(abre ? 20 : 21);
    }

    @Test
    void deve_contar_o_429_como_falha_do_provedor() {
        // prova: docs/integrations.md seção 4, o que vira ProviderUnavailableException conta · mata: ignorar o 429
        servidor.stubFor(pedidoDeContas().willReturn(limite("1")));
        chamarContas(21);

        assertThat(recebidos(pedidoDeContas())).hasSize(20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expirado", "revogado", "invalido"})
    void deve_nao_contar_consentimento_nem_payload_invalido(String tipo) {
        // prova: o provedor respondeu · mata: contar todo erro da porta
        servidor.stubFor(pedidoDeContas().willReturn(switch (tipo) {
            case "expirado" -> consentimentoExpirado();
            case "revogado" -> consentimentoRevogado();
            default -> okJson("{");
        }));

        chamarContas(25);

        assertThat(recebidos(pedidoDeContas())).hasSize(25);
    }

    @Test
    void deve_tentar_de_novo_so_depois_de_sessenta_segundos_no_relogio_da_aplicacao() {
        // prova: meia-abertura em 60 s · mata: relógio próprio do Resilience4j; reabrir cedo; nunca reabrir
        servidor.stubFor(pedidoDeContas().willReturn(aResponse().withStatus(500)));
        chamarContas(20);
        relogio.avancar(Duration.ofSeconds(58));
        chamarContas(1);
        assertThat(recebidos(pedidoDeContas())).hasSize(20);

        relogio.avancar(Duration.ofSeconds(3));
        servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of()))));

        assertThat(conector.fetchAccounts(acesso)).isEmpty();
        assertThat(recebidos(pedidoDeContas())).hasSize(21);
    }

    // ---- segredo ------------------------------------------------------------------------------------------------

    @Test
    void deve_nao_escrever_segredo_corpo_nem_dado_da_pessoa_em_log_excecao_ou_texto() {
        // prova: nada sai, nem em TRACE nem no erro do cliente HTTP · mata: logar o corpo, o pedido do token ou o
        // cabeçalho; mensagem com o corpo do erro
        String descricao = "test descricao reservada";
        String credencialNova = "test-credencial-reservada";
        String endereco = "https://volta.exemplo/sessao-reservada";
        StringBuilder saiu = new StringBuilder();
        try (LogsCapturados logs = new LogsCapturados(Level.TRACE)) {
            abrir();
            servidor.stubFor(pedidoDeInicio()
                    .willReturn(inicioCriado(REFERENCIA, credencialNova, endereco, PRAZO)));
            servidor.stubFor(pedidoDeContas().willReturn(okJson(corpoDeContas(List.of(new Conta("test-conta-1",
                    ExternalAccount.Type.CHECKING, "test nome reservado", "4321", "BRL", "7654.32"))))));
            servidor.stubFor(pedidoDePagina(null).willReturn(okJson(corpoDePagina(List.of(
                    new Item("test-t1", "test-conta-1", false, "-8765.43", "BRL", DESDE, descricao, null),
                    new Item("test-t2", "test-conta-1", false, "-6543.219", "BRL", DESDE, descricao, null)), null))));
            saiu.append(conector.startConnection(
                    new ConnectionRequest(UUID.randomUUID(), null, URI.create("https://volta.exemplo/x"))));
            saiu.append(conector.fetchAccounts(acesso)).append(primeiraPagina()).append(acesso).append(conector);
            for (ResponseDefinitionBuilder falha : List.of(tokenRecusado(), consentimentoRevogado(),
                    okJson("{\"corpo-reservado\":"), aResponse().withStatus(500).withBody("corpo-reservado"),
                    aResponse().withFault(Fault.MALFORMED_RESPONSE_CHUNK))) {
                servidor.stubFor(pedidoDeContas().willReturn(falha));
                Throwable e = catchThrowable(() -> conector.fetchAccounts(acesso));
                java.io.StringWriter pilha = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(pilha));
                saiu.append(pilha);
            }
            saiu.append(logs.texto());
        }

        assertThat(saiu.toString()).doesNotContain(token, credencialNova, credencial.value(), "sessao-reservada",
                String.valueOf(variaveis.get("FINTRACK_AGGREGATOR_CLIENT_SECRET")), descricao, "test nome reservado",
                "7654.32", "8765.43", "6543.219", "corpo-reservado");
    }
}
