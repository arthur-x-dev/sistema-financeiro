package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Tag;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * Exemplo de teste de propriedade (jqwik) da própria infraestrutura: o que o ADR-0002 4.1 pede às propriedades de
 * {@code Money} e parcelas (invariante sobre entradas geradas, contraexemplo vira vermelho com semente) é provado
 * aqui sobre o {@link TestClock}, para a Fase 2 já encontrar o motor funcionando sob a JUnit Platform do Boot 4.
 */
@Tag("propriedade")
class PropriedadeExemploTest {

    private static final AtomicInteger TENTATIVAS = new AtomicInteger();

    /**
     * O plano de PR roda 200 tentativas (jqwik.properties); o noturno, 10 000 (-Djqwik.tries.default=10000).
     * Sem o sistema, o padrão esperado é o do PR.
     */
    @AfterContainer
    static void deve_ter_rodado_o_numero_de_tentativas_do_plano() {
        int esperado = Integer.getInteger("jqwik.tries.default", 200);
        assertThat(TENTATIVAS.get()).as("tentativas da propriedade de domínio grande").isEqualTo(esperado);
    }

    @Property
    void deve_produzir_instantes_estritamente_crescentes_quando_le_n_vezes(@ForAll @IntRange(min = 2, max = 500) int leituras) {
        // dado
        TestClock relogio = new TestClock();

        // quando
        Instant anterior = relogio.instant();
        for (int i = 1; i < leituras; i++) {
            Instant atual = relogio.instant();

            // então
            assertThat(atual).isAfter(anterior);
            assertThat(Duration.between(anterior, atual)).isEqualTo(TestClock.PASSO);
            anterior = atual;
        }
    }

    @Property
    void deve_somar_exatamente_o_salto_quando_avanca_qualquer_duracao_nao_negativa(
            @ForAll @LongRange(min = 0, max = 31_536_000L) long segundos) {
        // dado
        TENTATIVAS.incrementAndGet();
        TestClock relogio = new TestClock();

        // quando
        relogio.avancar(Duration.ofSeconds(segundos));

        // então
        assertThat(relogio.instant()).isEqualTo(TestClock.INICIO.plusSeconds(segundos));
    }
}
