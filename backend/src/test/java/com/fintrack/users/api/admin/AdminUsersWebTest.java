package com.fintrack.users.api.admin;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.users.application.port.in.ListUsers;
import com.jayway.jsonpath.JsonPath;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0037: {@code GET /api/v1/admin/users} na fatia: o que a rota entrega ao caso de uso e o que ela recusa. */
@WebMvcTest(controllers = AdminUsersController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class AdminUsersWebTest {

    private static final String ROTA = "/api/v1/admin/users";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID ADMIN = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    ListUsers listagem;

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ADMIN,
                List.of("USER", "ADMIN"), UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(listagem.list(any())).thenAnswer(i -> {
            ListUsers.Query consulta = i.getArgument(0);
            return Pagina.de(List.of(new ListUsers.User(CONTA, "test-ana@exemplo.com", "Teste Ana", List.of("USER"),
                    ListUsers.Status.LOCKED, Instant.parse("2026-01-15T12:00:00Z"))), consulta.page(), 41);
        });
    }

    private static MockHttpServletRequestBuilder pedido() {
        return get(ROTA).header("Authorization", "Bearer " + BOM).with(r -> {
            r.setRemoteAddr("203.0.113.7");
            return r;
        });
    }

    private ListUsers.Query consultaDe(MockHttpServletRequestBuilder pedido) throws Exception {
        mvc.perform(pedido).andExpect(status().isOk());
        ArgumentCaptor<ListUsers.Query> consulta = ArgumentCaptor.forClass(ListUsers.Query.class);
        verify(listagem).list(consulta.capture());
        return consulta.getValue();
    }

    @Test
    void deve_pedir_a_primeira_pagina_por_criacao_sem_filtro_e_devolver_a_conta() throws Exception {
        // prova: os padrões, o ator do token, o IP da conexão e a forma do corpo · mata: ordem padrão trocada; filtro
        // inventado; conteúdo vazio; metadados refeitos a partir do conteúdo
        ListUsers.Query consulta = consultaDe(pedido());

        assertThat(consulta).isEqualTo(new ListUsers.Query(ADMIN,
                new PedidoDePagina(0, 20, "createdAt", PedidoDePagina.Direcao.ASC), null, null, "203.0.113.7"));

        String corpo = mvc.perform(pedido()).andExpect(jsonPath("$.page.totalElements").value(41))
                .andExpect(jsonPath("$.page.totalPages").value(3)).andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> contas = JsonPath.read(corpo, "$.content");
        assertThat(contas).containsExactly(Map.of("id", CONTA.toString(), "email", "test-ana@exemplo.com",
                "displayName", "Teste Ana", "roles", List.of("USER"), "status", "LOCKED", "createdAt",
                "2026-01-15T12:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void deve_usar_a_ordem_padrao_quando_o_sort_vem_vazio(String sort) throws Exception {
        // prova: vazio é o mesmo que ausente · mata: sem o `isBlank` (a porta receberia campo e direção nulos)
        assertThat(consultaDe(pedido().param("sort", sort)).page())
                .isEqualTo(new PedidoDePagina(0, 20, "createdAt", PedidoDePagina.Direcao.ASC));
    }

    @ParameterizedTest
    @ValueSource(strings = {"createdAt", "email", "displayName"})
    void deve_repassar_a_pagina_e_a_ordem_pedidas(String campo) throws Exception {
        // prova: os três campos ordenáveis e o tamanho máximo · mata: campo fora da lista branca; page ou size fixos
        assertThat(consultaDe(pedido().param("page", "3").param("size", "100").param("sort", campo + ",desc")).page())
                .isEqualTo(new PedidoDePagina(3, 100, campo, PedidoDePagina.Direcao.DESC));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "LOCKED", "PENDING_DELETION"})
    void deve_repassar_o_status_e_o_texto_buscado_como_vieram(String situacao) throws Exception {
        // prova: os filtros chegam à porta · mata: status ou busca descartados; busca aparada ou em minúsculas
        ListUsers.Query consulta = consultaDe(pedido().param("status", situacao).param("q", " Ana "));

        assertThat(consulta.status()).isEqualTo(ListUsers.Status.valueOf(situacao));
        assertThat(consulta.search()).isEqualTo(" Ana ");
    }

    @Test
    void deve_nao_filtrar_quando_a_busca_vem_em_branco_e_o_status_vazio() throws Exception {
        // prova: campo vazio do formulário não filtra · mata: busca de espaços; status vazio virando 400
        ListUsers.Query consulta = consultaDe(pedido().param("q", "   ").param("status", ""));

        assertThat(consulta.search()).isNull();
        assertThat(consulta.status()).isNull();
    }

    @Test
    void deve_aceitar_a_busca_do_tamanho_de_um_e_mail() throws Exception {
        // prova: 254 entra · mata: `>=` no lugar de `>`
        assertThat(consultaDe(pedido().param("q", "a".repeat(254))).search()).hasSize(254);
    }

    @ParameterizedTest
    @CsvSource({"size, 101", "size, 0", "page, -1", "sort, passwordHash", "status, active", "status, DELETED"})
    void deve_recusar_o_parametro_fora_do_contrato_sem_consultar(String parametro, String valor) throws Exception {
        // prova: limites de página, lista branca e status exato · mata: clamp silencioso; status sem caixa; 500
        mvc.perform(pedido().param(parametro, valor))
                .andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(parametro));
        verifyNoInteractions(listagem);
    }

    @Test
    void deve_recusar_a_busca_longa_demais_ou_com_caractere_nulo_sem_consultar() throws Exception {
        // prova: 255 e U+0000, no meio ou no começo, são 400 em `q` · mata: sem o teto; sem a conferência do nulo (500 do
        // Postgres); `indexOf > 0`, que deixaria passar o nulo na primeira posição
        for (String q : new String[] {"a".repeat(255), "a\0b", "\0ana"}) {
            mvc.perform(pedido().param("q", q))
                    .andExpect(problema(400, "validation", ROTA))
                    .andExpect(jsonPath("$.errors[0].field").value("q"));
        }
        verifyNoInteractions(listagem);
    }
}
