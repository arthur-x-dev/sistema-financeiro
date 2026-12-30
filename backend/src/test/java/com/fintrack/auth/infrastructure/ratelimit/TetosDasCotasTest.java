package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** M-0037 (sobreviventes declarados na M-0015): teto zero fecharia a rota para todo mundo e derruba a partida. */
class TetosDasCotasTest {

    @ParameterizedTest
    @CsvSource({
        "0, 1, 1, FINTRACK_LOGIN_LIMIT_PER_IP",
        "1, 0, 1, FINTRACK_SIGNUP_LIMIT_PER_IP",
        "1, 1, 0, FINTRACK_FORGOT_LIMIT_PER_IP"})
    void deve_derrubar_a_partida_dizendo_a_variavel_quando_um_teto_e_zero(int login, int cadastro, int esqueci,
            String variavel) {
        // prova: cada teto é conferido · mata: conferência removida de um dos três; `< 0` no lugar de `<= 0`
        assertThatThrownBy(() -> new TetosDasCotas(login, cadastro, esqueci))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(variavel);
    }

    @Test
    void deve_aceitar_o_teto_um() {
        // prova: a fronteira de dentro · mata: `<= 1` no lugar de `<= 0`
        assertThatCode(() -> new TetosDasCotas(1, 1, 1)).doesNotThrowAnyException();
    }
}
