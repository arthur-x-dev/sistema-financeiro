package com.fintrack.shared.web;

import static com.fintrack.testsupport.ProblemaMatchers.campos;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import exemplo.fundacaohttp.ControladorDeDinheiro;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * M-0046: a forma JSON do dinheiro, {@code {"amount":"10.00","currency":"BRL"}}, com os conversores da aplicação. Tudo o
 * que foge dela é 400 {@code validation} no campo do dinheiro, sem arredondar nem converter.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import({FundacaoHttpDoSlice.class, ControladorDeDinheiro.class})
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@WithMockUser
class DinheiroWebTest {

    private static final String ROTA = "/api/v1/exemplo-dinheiro/eco";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    private MvcResult enviar(String corpo) throws Exception {
        return mvc.perform(post(ROTA).contentType(MediaType.APPLICATION_JSON).characterEncoding(StandardCharsets.UTF_8)
                .content(corpo)).andReturn();
    }

    private static String preco(String amount, String currency) {
        return "{\"price\":{\"amount\":" + amount + ",\"currency\":" + currency + "}}";
    }

    private JsonNode precoDaResposta(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return json.readTree(r.getResponse().getContentAsString()).get("price");
    }

    @ParameterizedTest
    @CsvSource({
        "10.00, BRL, 10.00", "10, BRL, 10.00", "10.5, BRL, 10.50", "0, BRL, 0.00", "-0.00, BRL, 0.00",
        "-0.50, BRL, -0.50", "1000, JPY, 1000", "1.5, KWD, 1.500", "1.2345, CLF, 1.2345",
        "999999999999.99, BRL, 999999999999.99", "-999999999999.99, BRL, -999999999999.99"})
    void deve_ler_o_texto_e_escrever_nas_casas_da_moeda(String entra, String moeda, String sai) throws Exception {
        // prova: valor como texto nos dois sentidos, nas casas da moeda, até 12 dígitos inteiros · mata: amount
        // numérico na saída; escala recebida devolvida; teto de 11; contar o sinal como dígito
        JsonNode devolvido = precoDaResposta(enviar(preco("\"" + entra + "\"", "\"" + moeda + "\"")));

        assertThat(devolvido).isEqualTo(json.readTree("{\"amount\":\"" + sai + "\",\"currency\":\"" + moeda + "\"}"));
    }

    @Test
    void deve_aceitar_a_moeda_antes_do_valor() throws Exception {
        // prova: a ordem dos campos não importa · mata: conversor que lê os campos por posição
        JsonNode devolvido = precoDaResposta(enviar("{\"price\":{\"currency\":\"KWD\",\"amount\":\"2\"}}"));

        assertThat(devolvido.get("amount").asString()).isEqualTo("2.000");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "\"10.001\"", "\"10.000\"", "\"10.0000\"",
        "\"1e2\"", "\"1E+2\"", "\"1.5e1\"",
        "\" 10\"", "\"10 \"", "\"10\\n\"", "\"+10\"", "\"--10\"", "\"1,50\"", "\"1_000\"", "\".5\"", "\"5.\"", "\"\"",
        "\"-\"", "\"NaN\"", "\"Infinity\"", "\"0x10\"", "\"\\u0661\\u0660\"", "\"\\uff11\\uff10\"",
        "\"1000000000000\"", "\"-1000000000000\"", "\"1000000000000.00\"",
        "10", "10.5", "true", "null", "[\"10\"]", "{\"v\":\"10\"}"})
    void deve_recusar_o_valor_quando_foge_da_forma(String amount) throws Exception {
        // prova: entrada estrita · mata: ler com `new BigDecimal` sem conferir a forma (expoente, `+`, dígito árabe);
        // trim; `find()` no lugar de `matches()`; aceitar número JSON; arredondar ou cortar casa; teto ausente
        MvcResult r = enviar(preco(amount, "\"BRL\""));

        assertRecusado(r, "price");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"1.0|JPY", "1.0000|KWD", "1.00000|CLF"})
    void deve_recusar_a_casa_a_mais_da_moeda(String amount, String moeda) throws Exception {
        // prova: o limite de casas é o da moeda · mata: 2 casas fixas na entrada
        assertRecusado(enviar(preco("\"" + amount + "\"", "\"" + moeda + "\"")), "price");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"brl\"", "\"XXX\"", "\"ABC\"", "\"\"", "\" BRL\"", "986", "null", "[\"BRL\"]"})
    void deve_recusar_a_moeda_quando_nao_e_o_codigo_exato(String moeda) throws Exception {
        // prova: moeda exata, como texto · mata: maiúscula automática; número convertido em texto; 500 pela exceção
        // do CurrencyCode
        assertRecusado(enviar(preco("\"10\"", moeda)), "price");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"price\":{\"amount\":\"10\"}}",
        "{\"price\":{\"currency\":\"BRL\"}}",
        "{\"price\":{}}",
        "{\"price\":{\"amount\":\"10\",\"currency\":\"BRL\",\"scale\":2}}",
        "{\"price\":\"10.00 BRL\"}",
        "{\"price\":10}",
        "{\"price\":[\"10\",\"BRL\"]}",
        "{\"price\":null}",
        "{}"})
    void deve_recusar_o_objeto_quando_falta_ou_sobra_campo(String corpo) throws Exception {
        // prova: os dois campos, só eles · mata: moeda padrão BRL; campo extra ignorado; NPE virando 500
        assertRecusado(enviar(corpo), "price");
    }

    @Test
    void deve_apontar_o_campo_da_lista_quando_o_dinheiro_dentro_dela_e_ruim() throws Exception {
        // prova: a regra vale onde o `Money` estiver · mata: conferência feita só no controller ou em um campo
        MvcResult r = enviar("{\"price\":{\"amount\":\"1\",\"currency\":\"BRL\"},"
                + "\"items\":[{\"amount\":1,\"currency\":\"BRL\"}]}");

        assertRecusado(r, "items");
    }

    @Test
    void deve_voltar_igual_quando_serializa_e_le_de_novo() {
        // prova (ADR-0002 4.1): a ida e volta preserva valor e moeda · mata: conversão por `double`; escala perdida
        Random sorteio = new Random(46);
        for (String codigo : new String[] {"BRL", "JPY", "KWD", "CLF"}) {
            CurrencyCode moeda = new CurrencyCode(codigo);
            long teto = 1_000_000_000_000L * BigDecimal.ONE.movePointRight(moeda.decimalPlaces()).longValueExact();
            for (int i = 0; i < 200; i++) {
                Money original = new Money(BigDecimal.valueOf(sorteio.nextLong(-teto + 1, teto), moeda.decimalPlaces()),
                        moeda);

                String texto = json.writeValueAsString(original);

                assertThat(json.readTree(texto).get("amount").isString()).as(texto).isTrue();
                assertThat(json.readValue(texto, Money.class)).as(texto).isEqualTo(original);
            }
        }
    }

    private void assertRecusado(MvcResult r, String campo) throws Exception {
        status().isBadRequest().match(r);
        problema(400, "validation", ROTA).match(r);
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly(campo);
    }
}
