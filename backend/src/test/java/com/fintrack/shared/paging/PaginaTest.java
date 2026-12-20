package com.fintrack.shared.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** A resposta paginada do ADR-0001 seção 2: {@code {content: [...], page: {number, size, totalElements, totalPages}}}. */
class PaginaTest {

    private static final Set<String> PERMITIDOS = Set.of("nome");

    private static PedidoDePagina pedido(int page, int size) {
        return PedidoDePagina.de(page, size, null, PERMITIDOS);
    }

    @ParameterizedTest(name = "total {0} com tamanho {1} dá {2} página(s)")
    @CsvSource({"0,20,0", "1,20,1", "19,20,1", "20,20,1", "21,20,2", "40,20,2", "41,20,3", "45,20,3", "100,100,1", "101,100,2"})
    void deve_arredondar_o_total_de_paginas_para_cima_quando_o_total_nao_divide_o_tamanho(long total, int size, int paginas) {
        // quando
        Pagina<String> pagina = Pagina.de(List.of(), pedido(0, size), total);

        // então
        assertThat(pagina.page().totalPages()).isEqualTo(paginas);
        assertThat(pagina.page().totalElements()).isEqualTo(total);
    }

    @Test
    void deve_repetir_numero_e_tamanho_do_pedido_quando_a_ultima_pagina_vem_curta() {
        // quando: 45 itens, página 2 de tamanho 20 traz 5
        Pagina<String> pagina = Pagina.de(List.of("a", "b", "c", "d", "e"), pedido(2, 20), 45);

        // então: size é o pedido, não o tamanho do conteúdo
        assertThat(pagina.page().number()).isEqualTo(2);
        assertThat(pagina.page().size()).isEqualTo(20);
        assertThat(pagina.content()).hasSize(5);
    }

    @Test
    void deve_serializar_exatamente_content_e_page_quando_vai_para_json() {
        // dado
        JsonMapper json = JsonMapper.builder().build();

        // quando
        String escrito = json.writeValueAsString(Pagina.de(List.of("a"), pedido(1, 20), 21));

        // então
        assertThat(json.readTree(escrito).propertyNames()).containsExactlyInAnyOrder("content", "page");
        assertThat(json.readTree(escrito).get("page").propertyNames())
                .containsExactlyInAnyOrder("number", "size", "totalElements", "totalPages");
        assertThat(escrito).contains("\"content\":[\"a\"]", "\"number\":1", "\"size\":20", "\"totalElements\":21",
                "\"totalPages\":2");
    }

    @Test
    void deve_recusar_total_negativo_quando_o_chamador_erra_a_contagem() {
        assertThatThrownBy(() -> Pagina.de(List.of(), pedido(0, 20), -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_aceitar_conteudo_vazio_quando_a_pagina_pedida_passa_do_fim() {
        // quando
        Pagina<String> pagina = Pagina.de(List.of(), pedido(9, 20), 45);

        // então: pedir além do fim não é erro; devolve vazio e o total real
        assertThat(pagina.content()).isEmpty();
        assertThat(pagina.page().totalPages()).isEqualTo(3);
    }
}
