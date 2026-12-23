package com.fintrack.auth.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** M-0006, coberto na M-0007 (mutante do PIT): o validador deixa o nulo para o {@code @NotNull}. */
class ConsentimentosObrigatoriosValidatorTest {

    @Test
    void deve_aceitar_o_nulo_que_e_assunto_do_NotNull() {
        // prova: a convenção do Bean Validation, um erro só para o campo ausente · mata: nulo tratado como inválido
        assertThat(new ConsentimentosObrigatoriosValidator().isValid(null, null)).isTrue();
    }
}
