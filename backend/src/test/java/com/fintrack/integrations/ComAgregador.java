package com.fintrack.integrations;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.fintrack.integrations.contrato.AgregadorDeTeste;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0064: a aplicação com o conector simulado apontado para um WireMock da JVM. O comportamento do provedor é escolhido
 * pela instituição do pedido e fica fixo, para nenhum caso depender de outro. Referência, credencial e token do
 * {@code handoff} derivam do id da conexão: cada caso os reconhece sem combinar nada.
 */
public abstract class ComAgregador {

    /** Aceita e responde na hora. */
    public static final String NUBANK = "019b76da-a800-7000-8000-000000000001";
    public static final String C6 = "019b76da-a800-7000-8000-000000000002";
    /** 500 depois de {@link #ESPERA_DO_LENTO_MS}. */
    public static final String LENTO_E_FORA = "019b76da-a800-7000-8000-000000000003";
    /** Aceita e responde na hora; só o caso do clique duplo usa. */
    public static final String ITAU = "019b76da-a800-7000-8000-000000000004";
    /** Aceita depois de {@link #ESPERA_DO_LENTO_MS}. */
    public static final String LENTO = "019b76da-a800-7000-8000-000000000005";
    /** 429 com {@code Retry-After}. */
    public static final String LIMITADO = "019b76da-a800-7000-8000-000000000006";
    /** 500. */
    public static final String FORA = "019b76da-a800-7000-8000-000000000007";
    /** 400 {@code invalid_request}: a resposta que o conector traduz em payload inválido. */
    public static final String RECUSADO = "019b76da-a800-7000-8000-000000000008";

    static final int ESPERA_DO_LENTO_MS = 4_000;
    private static final String CONEXOES = "/sim/v1/connections";

    protected static final WireMockServer PROVEDOR = new WireMockServer(wireMockConfig().dynamicPort());
    private static final Map<String, Object> VARIAVEIS;

    static {
        PROVEDOR.start();
        PROVEDOR.stubFor(post(urlPathEqualTo("/sim/v1/token")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"accessToken\":\"test-token-de-cliente\",\"tokenType\":\"Bearer\",\"expiresIn\":3600}")));
        PROVEDOR.stubFor(post(urlPathEqualTo(CONEXOES)).atPriority(10).willReturn(aceite()));
        PROVEDOR.stubFor(de(LENTO).willReturn(aceite().withFixedDelay(ESPERA_DO_LENTO_MS)));
        PROVEDOR.stubFor(de(LENTO_E_FORA).willReturn(aResponse().withStatus(500)
                .withFixedDelay(ESPERA_DO_LENTO_MS)));
        PROVEDOR.stubFor(de(LIMITADO).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")
                .withBody("{\"code\":\"too_many_requests\",\"message\":\"test-mensagem-do-provedor\"}")));
        PROVEDOR.stubFor(de(FORA).willReturn(aResponse().withStatus(500).withBody("test-mensagem-do-provedor")));
        PROVEDOR.stubFor(de(RECUSADO).willReturn(aResponse().withStatus(400)
                .withBody("{\"code\":\"invalid_request\",\"message\":\"test-mensagem-do-provedor\"}")));
        VARIAVEIS = AgregadorDeTeste.variaveis("simulado", PROVEDOR.baseUrl());
    }

    @DynamicPropertySource
    static void agregador(DynamicPropertyRegistry registro) {
        VARIAVEIS.forEach((nome, valor) -> registro.add(nome, () -> valor));
    }

    private static com.github.tomakehurst.wiremock.client.MappingBuilder de(String instituicao) {
        return post(urlPathEqualTo(CONEXOES)).atPriority(1)
                .withRequestBody(matchingJsonPath("$.institutionId", com.github.tomakehurst.wiremock.client.WireMock
                        .equalTo(instituicao)));
    }

    private static ResponseDefinitionBuilder aceite() {
        String id = "{{jsonPath request.body '$.clientReference'}}";
        return aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                .withTransformers("response-template")
                .withBody("{\"connectionId\":\"sim-" + id + "\",\"connectionSecret\":\"test-credencial-" + id + "\","
                        + "\"handoff\":{\"type\":\"REDIRECT\",\"url\":\"https://provedor.exemplo/consentir?sessao="
                        + "test-handoff-" + id + "\",\"expiresAt\":\"2099-01-01T00:00:00Z\"}}");
    }

    /** Quantas vezes o provedor foi chamado para começar uma conexão com a instituição. */
    protected static int chamadasCom(String instituicao) {
        return PROVEDOR.findAll(postRequestedFor(urlPathEqualTo(CONEXOES)).withRequestBody(matchingJsonPath(
                "$.institutionId", com.github.tomakehurst.wiremock.client.WireMock.equalTo(instituicao)))).size();
    }

    protected static int chamadasDa(String conexao) {
        return PROVEDOR.findAll(postRequestedFor(urlPathEqualTo(CONEXOES)).withRequestBody(matchingJsonPath(
                "$.clientReference", com.github.tomakehurst.wiremock.client.WireMock.equalTo(conexao)))).size();
    }
}
