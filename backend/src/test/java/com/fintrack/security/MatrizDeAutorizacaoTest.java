package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao.Linha;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.security.MatrizDeAutorizacao.Rota;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** O verificador da matriz morde: rota nova sem linha e linha sem rota são acusadas (ADR-0002 4.2 (a)). */
@Tag("seguranca")
class MatrizDeAutorizacaoTest {

    private static final List<Linha> LINHAS = List.of(
            new Linha("GET", "/api/v1/x", Nivel.USER),
            new Linha("POST", "/api/v1/x", Nivel.ADMIN));

    @Test
    void deve_acusar_a_rota_sem_linha_quando_aparece_um_controller_novo() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("POST", "/api/v1/x"), new Rota("GET", "/api/v1/novo"));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(LINHAS, reais);

        // então
        assertThat(problemas).containsExactly("rota sem linha na matriz: GET /api/v1/novo");
    }

    @Test
    void deve_acusar_a_linha_sem_rota_quando_a_rota_deixa_de_existir() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(LINHAS, reais);

        // então
        assertThat(problemas).containsExactly("linha da matriz sem rota: POST /api/v1/x");
    }

    @Test
    void deve_tratar_metodo_e_caminho_juntos_quando_so_o_verbo_difere() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("DELETE", "/api/v1/x"));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(LINHAS, reais);

        // então
        assertThat(problemas).containsExactlyInAnyOrder(
                "rota sem linha na matriz: DELETE /api/v1/x", "linha da matriz sem rota: POST /api/v1/x");
    }

    @Test
    void deve_ficar_sem_problemas_quando_rotas_e_linhas_coincidem() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("POST", "/api/v1/x"));

        // então
        assertThat(MatrizDeAutorizacao.divergencias(LINHAS, reais)).isEmpty();
    }

    @Test
    void deve_ignorar_o_error_do_spring_quando_compara_com_o_mapeamento() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("POST", "/api/v1/x"), new Rota("ANY", "/error"));

        // então
        assertThat(MatrizDeAutorizacao.divergencias(LINHAS, reais)).isEmpty();
    }

    @Test
    void deve_conter_so_rotas_de_infraestrutura_e_sem_duplicata_quando_e_a_fase_0() {
        // então
        List<String> chaves = MatrizDeAutorizacao.LINHAS.stream().map(l -> l.metodo() + " " + l.caminho()).toList();
        assertThat(new HashSet<>(chaves)).hasSameSizeAs(chaves);
        assertThat(MatrizDeAutorizacao.LINHAS).allSatisfy(l -> {
            assertThat(l.caminho()).doesNotStartWith("/api/");
            assertThat(l.nivel()).isEqualTo(Nivel.PUBLICO);
        });
    }
}
