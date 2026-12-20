package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.f4b6a3.uuid.UuidCreator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Verificação da biblioteca de UUID v7 (ADR-0001 seção 1, "biblioteca fixada na ficha da Fase 0"): o que o
 * domínio exige de um id gerado na aplicação, antes de persistir, com o tempo vindo do {@code Clock} injetado.
 */
class UuidV7BibliotecaTest {

    private static long milissegundos(UUID id) {
        return id.getMostSignificantBits() >>> 16;
    }

    @Test
    void deve_gerar_versao_7_e_variante_rfc_quando_gera_a_partir_do_instante_do_clock() {
        // dado
        TestClock relogio = new TestClock();

        // quando
        UUID id = UuidCreator.getTimeOrderedEpoch(relogio.instant());

        // então
        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
        assertThat(id.toString()).hasSize(36).isEqualTo(id.toString().toLowerCase(java.util.Locale.ROOT));
    }

    @Test
    void deve_embutir_os_48_bits_de_milissegundos_do_instante_quando_usa_o_test_clock() {
        // dado
        TestClock relogio = new TestClock();

        // quando
        UUID id = UuidCreator.getTimeOrderedEpoch(relogio.instant());

        // então
        assertThat(milissegundos(id)).isEqualTo(TestClock.INICIO.toEpochMilli());
    }

    @Test
    void deve_ordenar_pelo_tempo_de_geracao_e_nao_repetir_quando_gera_dez_mil_ids_com_o_relogio_avancando() {
        // dado
        TestClock relogio = new TestClock();
        List<UUID> gerados = new ArrayList<>();

        // quando
        for (int i = 0; i < 10_000; i++) {
            gerados.add(UuidCreator.getTimeOrderedEpoch(relogio.instant()));
        }

        // então
        List<UUID> ordenados = new ArrayList<>(gerados);
        ordenados.sort(UUID::compareTo);
        assertThat(ordenados).isEqualTo(gerados);
        Set<UUID> unicos = new HashSet<>(gerados);
        assertThat(unicos).hasSize(gerados.size());
    }

    @Test
    void deve_distinguir_ids_do_mesmo_milissegundo_quando_gera_varios_com_o_mesmo_instante() {
        // quando
        Set<UUID> mesmoInstante = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            mesmoInstante.add(UuidCreator.getTimeOrderedEpoch(TestClock.INICIO));
        }

        // então
        assertThat(mesmoInstante).hasSize(1_000);
    }
}
