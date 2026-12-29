package com.fintrack.shared.web;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import exemplo.fundacaohttp.ControladorDeDominio;
import exemplo.fundacaohttp.ControladorDePaginacao;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * M-0042: um {@code Accept} que o Spring não consegue ler não tira o corpo do erro (ADR-0004, C1 e C7). Um caso por
 * ponto do {@code ManipuladorDeProblemas} que monta resposta de erro: o defeito é de cada um, não de um só.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import({FundacaoHttpDoSlice.class, ControladorDeDominio.class, ControladorDePaginacao.class})
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@WithMockUser
class AcceptMalformadoWebTest {

    private static final String BASE = "/api/v1/exemplo";
    private static final String DOMINIO = "/api/v1/exemplo-dominio";
    private static final String PAGINADO = "/api/v1/exemplo-paginado/itens";
    private static final String ILEGIVEL = ";;;";

    @Autowired
    MockMvc mvc;

    static Stream<Arguments> erros() {
        return Stream.of(
                // exceções do FinTrack
                Arguments.of("403 de papel", get(BASE + "/so-admin"), 403, "forbidden", BASE + "/so-admin"),
                Arguments.of("404 de domínio", get(DOMINIO + "/itens/00000000-0000-4000-8000-000000000001"), 404,
                        "not-found", DOMINIO + "/itens/00000000-0000-4000-8000-000000000001"),
                Arguments.of("409", post(DOMINIO + "/conflito"), 409, "conflict", DOMINIO + "/conflito"),
                Arguments.of("500", get(BASE + "/explode"), 500, "internal", BASE + "/explode"),
                // validação montada a partir do pedido e a partir do WebRequest
                Arguments.of("400 de paginação", get(PAGINADO).param("size", "101"), 400, "validation", PAGINADO),
                Arguments.of("400 de corpo", post(BASE + "/itens").contentType(MediaType.APPLICATION_JSON)
                        .content("{}"), 400, "validation", BASE + "/itens"),
                // o que o Spring MVC gera sozinho
                Arguments.of("404 de rota", get(BASE + "/nao-existe"), 404, "not-found", BASE + "/nao-existe"),
                Arguments.of("413", post(BASE + "/grande"), 413, "content-too-large", BASE + "/grande"),
                Arguments.of("418", get(BASE + "/status/418"), 418, "request-rejected", BASE + "/status/418"));
    }

    // prova: C1 e C7, o erro sai inteiro em problem+json · mata: resposta de erro sem Content-Type fixado em
    // qualquer um dos pontos que a montam (o Spring lê o Accept, não entende e descarta o corpo)
    @ParameterizedTest(name = "{0}")
    @MethodSource("erros")
    void deve_responder_o_problem_detail_quando_o_accept_e_ilegivel(String caso, MockHttpServletRequestBuilder pedido,
            int status, String codigo, String instance) throws Exception {
        mvc.perform(pedido.header(HttpHeaders.ACCEPT, ILEGIVEL))
                .andExpect(problema(status, codigo, instance));
    }

    // prova: C6 e C7 juntas no 429 · mata: corrigir só o caminho comum e esquecer o 429, ou perder o Retry-After
    @Test
    void deve_responder_429_com_corpo_e_retry_after_quando_o_accept_e_ilegivel() throws Exception {
        mvc.perform(get(DOMINIO + "/limite/30").header(HttpHeaders.ACCEPT, ILEGIVEL))
                .andExpect(problema(429, "rate-limited", DOMINIO + "/limite/30"))
                .andExpect(header().string("Retry-After", "30"));
    }

    // prova: C6 e C7 no 405 · mata: corpo recuperado por uma resposta nova que perde o Allow
    @Test
    void deve_responder_405_com_corpo_e_allow_quando_o_accept_e_ilegivel() throws Exception {
        mvc.perform(post(BASE + "/ok").header(HttpHeaders.ACCEPT, ILEGIVEL))
                .andExpect(problema(405, "method-not-allowed", BASE + "/ok"))
                .andExpect(header().string("Allow", "GET"));
    }

    // prova: C6 e C7 no 415 do PATCH · mata: idem, perdendo Accept ou Accept-Patch
    @Test
    void deve_responder_415_com_corpo_e_accept_patch_quando_o_accept_e_ilegivel() throws Exception {
        mvc.perform(patch(BASE + "/itens/abc").contentType(MediaType.TEXT_PLAIN).content("x")
                        .header(HttpHeaders.ACCEPT, ILEGIVEL))
                .andExpect(problema(415, "unsupported-media-type", BASE + "/itens/abc"))
                .andExpect(header().string("Accept", "application/json"))
                .andExpect(header().string("Accept-Patch", "application/json"));
    }

    // prova: toda forma de Accept que tirava o corpo, não só as duas do achado; a de ISO-8859-1 é legível e
    // também tirava · mata: correção que reconhece literais («;;;», «a») ou só trata o Accept que não se lê, num
    // filtro, em vez de deixar de negociar o tipo do erro
    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"a", "text/html;q=2", "application/json;q=abc", "*/json", "a/b;q=\"",
        "application/json;charset=nao-existe", ";;;, application/json",
        "application/problem+json;charset=ISO-8859-1",
        "text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,"
                + "text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,"
                + "text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,"
                + "text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x,text/x"})
    void deve_responder_o_problem_detail_em_qualquer_forma_de_accept_invalido(String accept) throws Exception {
        mvc.perform(get(BASE + "/nao-existe").header(HttpHeaders.ACCEPT, accept))
                .andExpect(problema(404, "not-found", BASE + "/nao-existe"));
    }

    // prova: o Accept repetido com uma linha ilegível também · mata: correção que só olha o primeiro cabeçalho
    @Test
    void deve_responder_o_problem_detail_quando_a_segunda_linha_de_accept_e_ilegivel() throws Exception {
        mvc.perform(get(BASE + "/nao-existe").header(HttpHeaders.ACCEPT, "application/json", ILEGIVEL))
                .andExpect(problema(404, "not-found", BASE + "/nao-existe"));
    }

    // prova: D1, o pedido que daria certo segue 406, agora com corpo · mata: ignorar o Accept ilegível e responder 200
    @Test
    void deve_responder_406_com_problem_detail_quando_o_pedido_daria_certo_e_o_accept_e_ilegivel() throws Exception {
        mvc.perform(get(BASE + "/ok").header(HttpHeaders.ACCEPT, ILEGIVEL))
                .andExpect(problema(406, "not-acceptable", BASE + "/ok"));
    }

    // prova: GUARDA do comportamento atual (verde antes e depois): Accept vazio é como ausente · mata: tratar o
    // vazio como inválido; fixar problem+json também na resposta de sucesso
    @Test
    void deve_continuar_200_em_json_quando_o_accept_e_vazio() throws Exception {
        mvc.perform(get(BASE + "/ok").header(HttpHeaders.ACCEPT, ""))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/json"))
                .andExpect(jsonPath("$.situacao").value("ok"));
    }
}
