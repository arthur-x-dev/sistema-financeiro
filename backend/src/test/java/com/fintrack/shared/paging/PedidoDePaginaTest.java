package com.fintrack.shared.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0001 seção 2, «Listagem»: {@code page} 0-based, {@code size} padrão 20 e no máximo 100,
 * {@code sort=campo,asc|desc} com lista branca por recurso. Entrada fora disso é erro do cliente (a tradução para
 * 400 {@code validation} com {@code errors[]} é provada em {@link PaginacaoWebTest}).
 */
class PedidoDePaginaTest {

    private static final Set<String> PERMITIDOS = Set.of("nome", "criadoEm");

    @Test
    void deve_usar_pagina_0_tamanho_20_e_sem_ordem_quando_nada_e_informado() {
        // quando
        PedidoDePagina p = PedidoDePagina.de(null, null, null, PERMITIDOS);

        // então
        assertThat(p.page()).isZero();
        assertThat(p.size()).isEqualTo(20);
        assertThat(p.campo()).isNull();
        assertThat(p.offset()).isZero();
    }

    @Test
    void deve_calcular_o_offset_em_long_quando_pagina_e_tamanho_multiplicam_alem_de_int() {
        // quando
        PedidoDePagina p = PedidoDePagina.de(Integer.MAX_VALUE, 100, null, PERMITIDOS);

        // então: 2 147 483 647 × 100 não cabe em int
        assertThat(p.offset()).isEqualTo(214_748_364_700L);
    }

    @Test
    void deve_aceitar_o_tamanho_100_e_o_tamanho_1_quando_estao_nos_limites() {
        assertThat(PedidoDePagina.de(0, 100, null, PERMITIDOS).size()).isEqualTo(100);
        assertThat(PedidoDePagina.de(0, 1, null, PERMITIDOS).size()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {101, 1000, Integer.MAX_VALUE, 0, -1, Integer.MIN_VALUE})
    void deve_recusar_o_tamanho_quando_esta_fora_de_1_a_100(int size) {
        assertThatThrownBy(() -> PedidoDePagina.de(0, size, null, PERMITIDOS)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, Integer.MIN_VALUE})
    void deve_recusar_a_pagina_quando_e_negativa(int page) {
        assertThatThrownBy(() -> PedidoDePagina.de(page, 20, null, PERMITIDOS)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void deve_ler_campo_e_direcao_quando_o_sort_esta_na_lista_branca() {
        // quando
        PedidoDePagina p = PedidoDePagina.de(2, 10, "criadoEm,desc", PERMITIDOS);

        // então
        assertThat(p.page()).isEqualTo(2);
        assertThat(p.size()).isEqualTo(10);
        assertThat(p.campo()).isEqualTo("criadoEm");
        assertThat(p.direcao()).isEqualTo(PedidoDePagina.Direcao.DESC);
        assertThat(p.offset()).isEqualTo(20);
    }

    @Test
    void deve_assumir_asc_quando_o_sort_nao_traz_direcao() {
        assertThat(PedidoDePagina.de(0, 20, "nome", PERMITIDOS).direcao()).isEqualTo(PedidoDePagina.Direcao.ASC);
    }

    @Test
    void deve_aceitar_a_direcao_em_qualquer_caixa_quando_o_campo_e_permitido() {
        assertThat(PedidoDePagina.de(0, 20, "nome,DESC", PERMITIDOS).direcao()).isEqualTo(PedidoDePagina.Direcao.DESC);
        assertThat(PedidoDePagina.de(0, 20, "nome,Asc", PERMITIDOS).direcao()).isEqualTo(PedidoDePagina.Direcao.ASC);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "senhaHash,asc",           // campo fora da lista branca
        "NOME,asc",                // a lista branca é exata, com caixa
        "nome ,asc",               // espaço não é normalizado
        "nome,ascendente",         // direção inválida
        "nome,asc,criadoEm,desc",  // um campo só
        "nome,",                   // direção vazia
        ",asc",                    // campo vazio
        "nome; DROP TABLE users",  // injeção nunca chega a virar ORDER BY
        "nome,asc;--",
        "nome' OR '1'='1,asc",
        "(select 1),asc"})
    void deve_recusar_o_sort_quando_nao_e_campo_permitido_com_direcao_valida(String sort) {
        assertThatThrownBy(() -> PedidoDePagina.de(0, 20, sort, PERMITIDOS)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void deve_tratar_como_ausente_quando_o_sort_e_so_espaco() {
        assertThat(PedidoDePagina.de(0, 20, "   ", PERMITIDOS).campo()).isNull();
    }

    @Test
    void deve_tratar_como_ausente_quando_o_sort_vem_vazio() {
        // prova (M-0033): sort= é parâmetro não informado, como o texto em branco acima · mata: isBlank trocado por
        // == null no vazio; recusar com 400 só o vazio
        PedidoDePagina p = PedidoDePagina.de(0, 20, "", PERMITIDOS);

        assertThat(p.campo()).isNull();
        assertThat(p.direcao()).isNull();
    }

    @Test
    void deve_recusar_qualquer_sort_quando_a_lista_branca_do_recurso_esta_vazia() {
        assertThatThrownBy(() -> PedidoDePagina.de(0, 20, "nome,asc", Set.of())).isInstanceOf(RuntimeException.class);
    }
}
