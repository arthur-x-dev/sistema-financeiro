package com.fintrack.integrations.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0059: {@code ^[a-z][a-z0-9-]{1,30}$}. A suíte roda em locale turco: nada de converter caixa. */
class ProviderIdTest {

    @ParameterizedTest
    @ValueSource(strings = {"simulado", "ab", "a1-b", "a-", "abcdefghijklmnopqrstuvwxyz01234"})
    void deve_guardar_o_id_como_veio(String id) {
        // prova: de 2 a 31 caracteres · mata: limite inferior ou superior deslocado em 1
        assertThat(new ProviderId(id).value()).isEqualTo(id);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "a", "abcdefghijklmnopqrstuvwxyz012345", "SIMULADO", "Simulado", "1ab", "-ab", "a_b",
            "a b", "a/b", "simulado\n", " simulado", "s\u0131mulado"})
    void deve_recusar_o_que_nao_cumpre_o_formato(String id) {
        // prova: o id vira nome de variável e trecho de rota · mata: `find` no lugar de `matches` (aceita "\n" no fim);
        // normalizar para minúscula antes de conferir; classe Unicode (\p{L}) no lugar de a-z
        assertThatThrownBy(() -> new ProviderId(id)).isInstanceOfAny(IllegalArgumentException.class,
                NullPointerException.class);
    }
}
