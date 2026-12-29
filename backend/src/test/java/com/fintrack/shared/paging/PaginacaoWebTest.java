package com.fintrack.shared.paging;

import static com.fintrack.testsupport.ProblemaMatchers.campos;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import exemplo.fundacaohttp.ControladorDePaginacao;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Paginação de ponta a ponta numa fatia {@code @WebMvcTest}: o JSON tem a forma do ADR-0001 e a entrada inválida
 * (tamanho acima de 100, página negativa, {@code sort} fora da lista branca) vira 400 {@code validation} com
 * {@code errors[{field, message}]} apontando o parâmetro.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import({FundacaoHttpDoSlice.class, ControladorDePaginacao.class})
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@WithMockUser
class PaginacaoWebTest {

    private static final String ROTA = "/api/v1/exemplo-paginado/itens";

    @Autowired
    MockMvc mvc;

    @Test
    void deve_devolver_a_primeira_pagina_de_20_quando_nao_ha_parametros() throws Exception {
        mvc.perform(get(ROTA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(20))
                .andExpect(jsonPath("$.content[0].nome").value("item-00"))
                .andExpect(jsonPath("$.page.number").value(0))
                .andExpect(jsonPath("$.page.size").value(20))
                .andExpect(jsonPath("$.page.totalElements").value(45))
                .andExpect(jsonPath("$.page.totalPages").value(3));
    }

    @Test
    void deve_devolver_a_ultima_pagina_curta_quando_pede_a_pagina_2() throws Exception {
        mvc.perform(get(ROTA).param("page", "2"))
                .andExpect(jsonPath("$.content.length()").value(5))
                .andExpect(jsonPath("$.content[0].nome").value("item-40"))
                .andExpect(jsonPath("$.page.number").value(2));
    }

    @Test
    void deve_entregar_campo_e_direcao_ao_controller_quando_o_sort_e_valido() throws Exception {
        mvc.perform(get(ROTA).param("sort", "criadoEm,desc"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Teste-Campo", "criadoEm"))
                .andExpect(header().string("X-Teste-Direcao", "DESC"));
    }

    @Test
    void deve_responder_200_sem_ordem_quando_o_sort_vem_vazio() throws Exception {
        // prova (M-0033): ?sort= não é erro · mata: exigir campo quando o parâmetro vem; ligar o sort como obrigatório
        mvc.perform(get(ROTA).param("sort", ""))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Teste-Campo", "null"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "size|101|size", "size|0|size", "size|-5|size", "size|abc|size",
        "page|-1|page", "page|um|page",
        "sort|senhaHash,asc|sort", "sort|nome,sideways|sort", "sort|nome; DROP TABLE users|sort"})
    void deve_responder_400_validation_apontando_o_parametro_quando_a_paginacao_e_invalida(String param, String valor,
            String campo) throws Exception {
        // quando
        MvcResult r = mvc.perform(get(ROTA).param(param, valor))

                // então
                .andExpect(problema(400, "validation", ROTA))
                .andReturn();
        assertThat(campos(r.getResponse().getContentAsString())).containsExactly(campo);
    }

    @Test
    void deve_nao_ecoar_o_valor_do_sort_malicioso_quando_responde_400() throws Exception {
        // quando
        MvcResult r = mvc.perform(get(ROTA).param("sort", "<script>alert(1)</script>,asc")).andReturn();

        // então: a mensagem de erro não devolve a entrada crua ao navegador
        assertThat(r.getResponse().getContentAsString()).doesNotContain("<script>");
    }
}
