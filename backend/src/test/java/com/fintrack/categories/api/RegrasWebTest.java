package com.fintrack.categories.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.categories.application.port.in.ListCategoryRules;
import com.fintrack.categories.application.port.in.UpdateCategoryRule;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.ProblemaMatchers;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0051, as quatro rotas na fatia: o que entra, o que é recusado e o que chega ao caso de uso. */
@WebMvcTest(controllers = CategoryRuleController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class RegrasWebTest {

    private static final String ROTA = "/api/v1/category-rules";
    private static final String BEARER = "test-bearer.de-mentira.bom";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final UUID CATEGORIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d");
    private static final CategoryRule REGRA = new CategoryRule(ID, CategoryRule.MatchField.MERCHANT,
            CategoryRule.MatchType.STARTS_WITH, "padaria", CATEGORIA, 5, CategoryRule.Source.LEARNED, 8);
    private static final String VALIDO = "\"matchField\":\"MERCHANT\",\"matchType\":\"EQUALS\",\"pattern\":\"Padaria\","
            + "\"categoryId\":\"0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d\"";

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean ListCategoryRules listar;
    @MockitoBean CreateCategoryRule criar;
    @MockitoBean UpdateCategoryRule editar;
    @MockitoBean DeleteCategoryRule excluir;

    @BeforeEach
    void anaEntrou() {
        when(autenticar.authenticate(BEARER)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    private static MockHttpServletRequestBuilder como(MockHttpServletRequestBuilder pedido) {
        return pedido.header("Authorization", "Bearer " + BEARER);
    }

    private static MockHttpServletRequestBuilder criacao(String corpo) {
        return como(post(ROTA)).contentType("application/json").content(corpo.getBytes(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequestBuilder edicao(String corpo) {
        return como(patch(ROTA + "/" + ID)).header("If-Match", "\"7\"").contentType("application/json")
                .content(corpo.getBytes(StandardCharsets.UTF_8));
    }

    private void recusado(MockHttpServletRequestBuilder pedido, String rota, String campo) throws Exception {
        String corpo = mvc.perform(pedido).andExpect(problema(400, "validation", rota)).andReturn().getResponse()
                .getContentAsString();
        assertThat(ProblemaMatchers.campos(corpo)).containsOnly(campo);
        verifyNoInteractions(listar, criar, editar, excluir);
    }

    private static PedidoDePagina pagina(int page, int size, String campo, PedidoDePagina.Direcao direcao) {
        return new PedidoDePagina(page, size, campo, direcao);
    }

    @Test
    void deve_listar_do_dono_do_bearer_por_prioridade() throws Exception {
        // prova: id do token, page 0, size 20, priority asc; a regra inteira na resposta · mata: dono por parâmetro;
        // outro padrão de ordem; campo a mais (userId, hitCount) ou a menos
        when(listar.list(any())).thenReturn(Pagina.de(List.of(REGRA),
                pagina(0, 20, "priority", PedidoDePagina.Direcao.ASC), 1));

        String corpo = mvc.perform(como(get(ROTA)).param("userId", CATEGORIA.toString())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        verify(listar).list(new ListCategoryRules.Query(ANA, pagina(0, 20, "priority", PedidoDePagina.Direcao.ASC)));
        Map<String, Object> item = JsonPath.read(corpo, "$.content[0]");
        assertThat(item).containsOnlyKeys("id", "matchField", "matchType", "pattern", "categoryId", "priority",
                "source", "version").containsEntry("matchField", "MERCHANT").containsEntry("matchType", "STARTS_WITH")
                .containsEntry("pattern", "padaria").containsEntry("categoryId", CATEGORIA.toString())
                .containsEntry("priority", 5).containsEntry("source", "LEARNED").containsEntry("version", 8);
    }

    @Test
    void deve_passar_a_pagina_e_a_ordem_ao_caso_de_uso() throws Exception {
        // prova: parâmetros chegam · mata: page, size ou sort ignorados
        when(listar.list(any())).thenReturn(Pagina.de(List.of(),
                pagina(2, 5, "pattern", PedidoDePagina.Direcao.DESC), 0));

        mvc.perform(como(get(ROTA)).param("page", "2").param("size", "5").param("sort", "pattern,desc"))
                .andExpect(status().isOk());

        verify(listar).list(new ListCategoryRules.Query(ANA, pagina(2, 5, "pattern", PedidoDePagina.Direcao.DESC)));
    }

    @ParameterizedTest
    @CsvSource({"sort,createdAt", "sort,source", "sort,category_id", "size,101", "page,-1"})
    void deve_recusar_o_parametro_fora_do_contrato(String nome, String valor) throws Exception {
        // prova: lista branca (G5) · mata: sort livre no ORDER BY
        recusado(como(get(ROTA)).param(nome, valor), ROTA, nome);
    }

    @Test
    void deve_criar_com_o_dono_o_ip_e_a_prioridade_100_e_responder_201() throws Exception {
        // prova: o comando e o padrão de priority (G4) · mata: 200; prioridade 0 quando ausente; padrão normalizado na
        // borda (quem normaliza é o caso de uso)
        when(criar.create(any())).thenReturn(REGRA);

        mvc.perform(criacao("{" + VALIDO + "}")).andExpect(status().isCreated());

        verify(criar).create(new CreateCategoryRule.Command(ANA, CategoryRule.MatchField.MERCHANT,
                CategoryRule.MatchType.EQUALS, "Padaria", CATEGORIA, 100, "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource({"0", "1000"})
    void deve_aceitar_a_prioridade_nas_duas_bordas(int prioridade) throws Exception {
        // prova: os limites são inclusivos · mata: min 1; max 999
        when(criar.create(any())).thenReturn(REGRA);

        mvc.perform(criacao("{" + VALIDO + ",\"priority\":" + prioridade + "}")).andExpect(status().isCreated());

        verify(criar).create(new CreateCategoryRule.Command(ANA, CategoryRule.MatchField.MERCHANT,
                CategoryRule.MatchType.EQUALS, "Padaria", CATEGORIA, prioridade, "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "matchField|",
        "matchField|null",
        "matchField|\"merchant\"",
        "matchField|0",
        "matchType|",
        "matchType|\"REGEX\"",
        "matchType|1",
        "pattern|",
        "pattern|null",
        "pattern|7",
        "pattern|\"a\\u000ab\"",
        "pattern|\"a\\u202eb\"",
        "pattern|\"a\\u0000bc\"",
        "pattern|\"a\\ud800bc\"",
        "pattern|\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"",
        "categoryId|",
        "categoryId|null",
        "categoryId|\"abc\"",
        "priority|-1",
        "priority|1001",
        "priority|1.5",
        "priority|\"10\""})
    void deve_recusar_o_campo_da_criacao_fora_do_contrato(String campo, String valor) throws Exception {
        // prova: cada conferência da borda · mata: enum sem olhar a caixa ou pelo ordinal; número como texto; texto
        // como número; 101 caracteres; campo opcional que não é
        var json = new java.util.LinkedHashMap<String, String>();
        json.put("matchField", "\"MERCHANT\"");
        json.put("matchType", "\"EQUALS\"");
        json.put("pattern", "\"Padaria\"");
        json.put("categoryId", "\"" + CATEGORIA + "\"");
        if (valor == null) {
            json.remove(campo);
        } else {
            json.put(campo, valor);
        }
        String corpo = json.entrySet().stream().map(e -> "\"" + e.getKey() + "\":" + e.getValue())
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));

        recusado(criacao(corpo), ROTA, campo);
    }

    @ParameterizedTest
    @CsvSource({"source", "version", "id", "userId", "hitCount"})
    void deve_recusar_o_campo_que_o_cliente_nao_manda(String campo) throws Exception {
        // prova: source é do servidor (M5) · mata: campo desconhecido ignorado; regra LEARNED criada pelo cliente
        recusado(criacao("{" + VALIDO + ",\"" + campo + "\":\"USER\"}"), ROTA, campo);
        recusado(edicao("{\"" + campo + "\":\"USER\"}"), ROTA + "/" + ID, campo);
    }

    @Test
    void deve_editar_com_a_versao_do_if_match_levando_so_o_que_veio() throws Exception {
        // prova: comando parcial e ETag · mata: versão ignorada; ausente virando padrão (priority 100); ETag ausente
        when(editar.update(any())).thenReturn(REGRA);

        mvc.perform(edicao("{\"pattern\":\"Outra\"}")).andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"8\""));
        mvc.perform(edicao("{\"matchField\":\"DESCRIPTION\",\"matchType\":\"CONTAINS\",\"categoryId\":\"" + CATEGORIA
                + "\",\"priority\":0}")).andExpect(status().isOk());

        verify(editar).update(new UpdateCategoryRule.Command(ANA, ID, 7, null, null, "Outra", null, null,
                "127.0.0.1"));
        verify(editar).update(new UpdateCategoryRule.Command(ANA, ID, 7, CategoryRule.MatchField.DESCRIPTION,
                CategoryRule.MatchType.CONTAINS, null, CATEGORIA, 0, "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"matchField\":null}|matchField",
        "{\"matchType\":null}|matchType",
        "{\"pattern\":null}|pattern",
        "{\"categoryId\":null}|categoryId",
        "{\"priority\":null}|priority",
        "{\"priority\":1001}|priority",
        "{\"pattern\":7}|pattern",
        "{}|body"})
    void deve_recusar_o_nulo_e_a_edicao_sem_campo(String corpo, String campo) throws Exception {
        // prova: não há campo opcional na regra; {} não é 200 · mata: null tratado como ausente; limites só no POST
        recusado(edicao(corpo), ROTA + "/" + ID, campo);
    }

    @Test
    void deve_exigir_o_if_match_na_forma_da_etag() throws Exception {
        // prova: pré-condição obrigatória · mata: sem If-Match vira versão 0; aceitar sem aspas
        recusado(como(patch(ROTA + "/" + ID)).contentType("application/json").content("{\"priority\":1}"),
                ROTA + "/" + ID, "If-Match");
        recusado(como(patch(ROTA + "/" + ID)).header("If-Match", "7").contentType("application/json")
                .content("{\"priority\":1}"), ROTA + "/" + ID, "If-Match");
    }

    @Test
    void deve_responder_204_na_exclusao_e_400_no_id_que_nao_e_uuid() throws Exception {
        // prova: comando do DELETE · mata: 200 com corpo; id ilegível virando 500
        mvc.perform(como(delete(ROTA + "/" + ID))).andExpect(status().isNoContent());
        verify(excluir).delete(new DeleteCategoryRule.Command(ANA, ID, "127.0.0.1"));

        mvc.perform(como(delete(ROTA + "/abc"))).andExpect(problema(400, "validation", ROTA + "/abc"));
    }
}
