package com.fintrack.auth.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.application.port.in.ConsentPurpose;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

/** M-0006, coberto na M-0007 (mutante do PIT): o validador deixa o nulo para o {@code @NotNull}. */
class ConsentimentosObrigatoriosValidatorTest {

    @Test
    void deve_aceitar_o_nulo_que_e_assunto_do_NotNull() {
        // prova: a convenção do Bean Validation, um erro só para o campo ausente · mata: nulo tratado como inválido
        assertThat(new ConsentimentosObrigatoriosValidator().isValid(null, null)).isTrue();
    }

    @Test
    void deve_aceitar_exatamente_os_dois_obrigatorios_e_recusar_o_compartilhamento_bancario() {
        // prova (M-0013): BANK_SHARING é consentimento próprio, nunca embutido no cadastro · mata: só conferir que os
        // dois obrigatórios estão na lista; conferir só o tamanho
        ConsentimentosObrigatoriosValidator validador = new ConsentimentosObrigatoriosValidator();

        assertThat(validador.isValid(EnumSet.of(ConsentPurpose.TERMS, ConsentPurpose.DATA_PROCESSING), null)).isTrue();
        assertThat(validador.isValid(EnumSet.allOf(ConsentPurpose.class), null)).isFalse();
        assertThat(validador.isValid(EnumSet.of(ConsentPurpose.TERMS, ConsentPurpose.BANK_SHARING), null)).isFalse();
        assertThat(validador.isValid(EnumSet.of(ConsentPurpose.DATA_PROCESSING), null)).isFalse();
    }
}
