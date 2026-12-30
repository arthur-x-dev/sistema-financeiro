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
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.ListCategories;
import com.fintrack.categories.application.port.in.RenameCategory;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0048, as quatro rotas na fatia: o que entra, o que é recusado e o que chega ao caso de uso. */
@WebMvcTest(controllers = CategoryController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class CategoriasWebTest {

    private static final String ROTA = "/api/v1/categories";
    private static final String BEARER = "test-bearer.de-mentira.bom";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final UUID PAI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d");
    private static final Category PETS = new Category(ID, "Pets", Category.Kind.EXPENSE, null, false, 8);

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean ListCategories listar;
    @MockitoBean CreateCategory criar;
    @MockitoBean RenameCategory renomear;
    @MockitoBean DeleteCategory excluir;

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
        MvcResult r = mvc.perform(pedido).andExpect(problema(400, "validation", rota)).andReturn();
        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsOnly(campo);
        verifyNoInteractions(listar, criar, renomear, excluir);
    }

    @Test
    void deve_listar_do_dono_do_bearer_com_os_padroes_e_omitir_o_pai_ausente() throws Exception {
        // prova: id do token, page 0, size 20, name asc; parentId só quando há · mata: dono por parâmetro; outro padrão;
        // «parentId»: null
        when(listar.list(any())).thenReturn(Pagina.de(
                List.of(PETS, new Category(PAI, "Ração", Category.Kind.EXPENSE, ID, false, 0)),
                new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.ASC), 2));

        String corpo = mvc.perform(como(get(ROTA)).param("userId", PAI.toString())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        verify(listar).list(new ListCategories.Query(ANA,
                new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.ASC), null));
        Map<String, Object> primeiro = JsonPath.read(corpo, "$.content[0]");
        assertThat(primeiro).containsOnlyKeys("id", "name", "kind", "system", "version").containsEntry("version", 8);
        assertThat((String) JsonPath.read(corpo, "$.content[1].parentId")).isEqualTo(ID.toString());
    }

    @Test
    void deve_passar_o_filtro_a_pagina_e_a_ordem_ao_caso_de_uso() throws Exception {
        // prova: parâmetros chegam · mata: kind, page, size ou sort ignorados
        when(listar.list(any())).thenReturn(Pagina.de(List.of(),
                new PedidoDePagina(2, 5, "name", PedidoDePagina.Direcao.DESC), 0));

        mvc.perform(como(get(ROTA)).param("kind", "TRANSFER").param("page", "2").param("size", "5")
                .param("sort", "name,desc")).andExpect(status().isOk());

        verify(listar).list(new ListCategories.Query(ANA,
                new PedidoDePagina(2, 5, "name", PedidoDePagina.Direcao.DESC), Category.Kind.TRANSFER));
    }

    @ParameterizedTest
    @CsvSource({"kind,OUTRO", "kind,expense", "sort,createdAt", "sort,kind", "size,101", "page,-1"})
    void deve_recusar_o_parametro_fora_do_contrato(String nome, String valor) throws Exception {
        // prova: lista branca (G4) · mata: sort livre no ORDER BY; kind sem conferir a caixa; 500 no enum
        recusado(como(get(ROTA)).param(nome, valor), ROTA, nome);
    }

    @Test
    void deve_criar_com_o_dono_o_nome_aparado_e_o_ip_e_responder_201() throws Exception {
        // prova: o comando · mata: sem strip; parentId perdido; 200 no lugar de 201
        when(criar.create(any())).thenReturn(PETS);

        String corpo = mvc.perform(criacao("{\"name\":\"  Pets \",\"kind\":\"EXPENSE\",\"parentId\":\"" + PAI + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        verify(criar).create(new CreateCategory.Command(ANA, "Pets", Category.Kind.EXPENSE, PAI, "127.0.0.1"));
        Map<String, Object> resposta = JsonPath.read(corpo, "$");
        assertThat(resposta).containsOnlyKeys("id", "name", "kind", "system", "version");
    }

    @Test
    void deve_aceitar_o_nome_de_60_e_o_pai_nulo_como_raiz() throws Exception {
        // prova: o teto é inclusivo e parentId null é ausência · mata: max 59; 400 no null
        when(criar.create(any())).thenReturn(PETS);

        mvc.perform(criacao("{\"name\":\"" + "a".repeat(60) + "\",\"kind\":\"INCOME\",\"parentId\":null}"))
                .andExpect(status().isCreated());

        verify(criar).create(new CreateCategory.Command(ANA, "a".repeat(60), Category.Kind.INCOME, null, "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"kind\":\"EXPENSE\"}|name",
        "{\"name\":null,\"kind\":\"EXPENSE\"}|name",
        "{\"name\":\"   \",\"kind\":\"EXPENSE\"}|name",
        "{\"name\":\"a\\u000ab\",\"kind\":\"EXPENSE\"}|name",
        "{\"name\":\"a\\u202eb\",\"kind\":\"EXPENSE\"}|name",
        "{\"name\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"kind\":\"EXPENSE\"}|name",
        "{\"name\":7,\"kind\":\"EXPENSE\"}|name",
        "{\"name\":\"X\"}|kind",
        "{\"name\":\"X\",\"kind\":\"expense\"}|kind",
        "{\"name\":\"X\",\"kind\":0}|kind",
        "{\"name\":\"X\",\"kind\":\"EXPENSE\",\"parentId\":\"abc\"}|parentId",
        "{\"name\":\"X\",\"kind\":\"EXPENSE\",\"system\":true}|system",
        "{\"name\":\"X\",\"kind\":\"EXPENSE\",\"userId\":\"x\"}|userId",
        "{\"name\":\"X\",\"kind\":\"EXPENSE\",\"id\":\"x\"}|id",
        "{\"name\":\"X\",\"kind\":\"EXPENSE\",\"version\":3}|version"})
    void deve_recusar_o_corpo_da_criacao_fora_do_contrato(String corpo, String campo) throws Exception {
        // prova: nome visível de 1 a 60, kind exato e nada além dos três campos (M5) · mata: cada conferência; número
        // convertido em texto ou em ordinal do enum
        recusado(criacao(corpo), ROTA, campo);
    }

    @Test
    void deve_renomear_com_a_versao_do_if_match_e_devolver_a_etag_nova() throws Exception {
        // prova: comando e ETag · mata: versão ignorada; ETag ausente
        when(renomear.rename(any())).thenReturn(PETS);

        mvc.perform(edicao("{\"name\":\" Pets \"}")).andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"8\""));

        ArgumentCaptor<RenameCategory.Command> c = ArgumentCaptor.forClass(RenameCategory.Command.class);
        verify(renomear).rename(c.capture());
        assertThat(c.getValue()).isEqualTo(new RenameCategory.Command(ANA, ID, 7, "Pets", "127.0.0.1"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"name\":null}|name",
        "{\"name\":\"  \"}|name",
        "{\"name\":\"X\",\"kind\":\"INCOME\"}|kind",
        "{\"name\":\"X\",\"parentId\":null}|parentId"})
    void deve_recusar_o_corpo_da_edicao_que_muda_mais_que_o_nome(String corpo, String campo) throws Exception {
        // prova: PATCH muda só o nome · mata: kind ou parentId ignorados em silêncio
        recusado(edicao(corpo), ROTA + "/" + ID, campo);
    }

    @Test
    void deve_recusar_a_edicao_sem_campo() throws Exception {
        // prova: {} não é 200 sem efeito · mata: nome opcional
        mvc.perform(edicao("{}")).andExpect(problema(400, "validation", ROTA + "/" + ID));

        verifyNoInteractions(renomear);
    }

    @Test
    void deve_exigir_o_if_match_na_forma_da_etag() throws Exception {
        // prova: pré-condição obrigatória · mata: sem If-Match vira versão 0; aceitar sem aspas
        recusado(como(patch(ROTA + "/" + ID)).contentType("application/json").content("{\"name\":\"X\"}"),
                ROTA + "/" + ID, "If-Match");
        recusado(como(patch(ROTA + "/" + ID)).header("If-Match", "7").contentType("application/json")
                .content("{\"name\":\"X\"}"), ROTA + "/" + ID, "If-Match");
    }

    @Test
    void deve_responder_204_na_exclusao_e_400_no_id_que_nao_e_uuid() throws Exception {
        // prova: comando do DELETE · mata: 200 com corpo; id ilegível virando 500
        mvc.perform(como(delete(ROTA + "/" + ID))).andExpect(status().isNoContent());
        verify(excluir).delete(new DeleteCategory.Command(ANA, ID, "127.0.0.1"));

        mvc.perform(como(delete(ROTA + "/abc"))).andExpect(problema(400, "validation", ROTA + "/abc"));
    }
}
