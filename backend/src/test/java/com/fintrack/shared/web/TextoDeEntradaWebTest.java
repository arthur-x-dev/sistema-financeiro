package com.fintrack.shared.web;

import static com.fintrack.testsupport.ProblemaMatchers.campos;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import exemplo.fundacaohttp.ControladorDeTexto;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * M-0033, a regra única do texto que entra no corpo: nenhuma string JSON leva U+0000 nem surrogate solto, esteja onde
 * estiver, sem anotação no campo. A rota é de teste, para a regra não depender de lista de campos.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import({FundacaoHttpDoSlice.class, ControladorDeTexto.class})
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
@WithMockUser
class TextoDeEntradaWebTest {

    private static final String ROTA = "/api/v1/exemplo-texto/eco";

    @Autowired
    MockMvc mvc;

    private static MockHttpServletRequestBuilder enviar(String corpo) {
        return post(ROTA).contentType(MediaType.APPLICATION_JSON).characterEncoding(StandardCharsets.UTF_8)
                .content(corpo);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "{\"texto\":\"a\\u0000b\"}|texto",
        "{\"texto\":\"\\u0000\"}|texto",
        "{\"texto\":\"a\\ud800\"}|texto",
        "{\"texto\":\"\\udc00a\"}|texto",
        "{\"texto\":\"\\udc00\\ud800\"}|texto",
        "{\"lista\":[\"ok\",\"a\\u0000\"]}|lista",
        "{\"interno\":{\"nome\":\"a\\u0000\"}}|nome"})
    void deve_recusar_o_texto_que_o_banco_nao_guarda_em_qualquer_lugar_do_corpo(String corpo, String campo)
            throws Exception {
        // prova: a regra é do corpo, não do campo · mata: anotação campo a campo; deixar lista ou objeto aninhado de fora;
        // só U+0000 (surrogate solto); contar surrogates sem olhar a ordem do par
        MvcResult r = mvc.perform(enviar(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(campos(r.getResponse().getContentAsString())).containsExactly(campo);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("Exception");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "{\"texto\":\"segredo-recusado\\u0000\"}",
        "{\"texto\":\"segredo-recusado\\ud800\"}"})
    void deve_deixar_o_valor_recusado_fora_da_excecao_e_da_resposta(String corpo) throws Exception {
        // prova: o recusado pode ser uma senha, e é a exceção que o Spring e o log imprimem · mata: o valor na mensagem
        // do InputMismatch (ou em qualquer causa dele); o valor no detail ou no errors[]
        MvcResult r = mvc.perform(enviar(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();

        Throwable resolvida = r.getResolvedException();
        assertThat(resolvida).isInstanceOf(HttpMessageNotReadableException.class)
                .hasCauseInstanceOf(MismatchedInputException.class);
        for (Throwable causa = resolvida; causa != null; causa = causa.getCause()) {
            assertThat(causa.toString()).doesNotContain("segredo-recusado");
        }
        assertThat(r.getResponse().getContentAsString()).doesNotContain("segredo-recusado");
    }

    @Test
    void deve_entregar_como_veio_o_texto_legitimo() throws Exception {
        // prova: par de surrogates, controle comum e U+FFFF passam · mata: recusar todo surrogate; recusar todo controle
        // (senha e nome do cadastro aceitam hoje); aparar ou apagar caractere em silêncio
        mvc.perform(enviar("{\"texto\":\"\\ud83d\\ude00 a\\nb\\t\\u0001\\uffff \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.texto").value("\ud83d\ude00 a\nb\t\u0001\uffff "));
    }
}
