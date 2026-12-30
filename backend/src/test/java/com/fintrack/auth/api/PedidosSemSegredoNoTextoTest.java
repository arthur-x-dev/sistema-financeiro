package com.fintrack.auth.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0034, o corpo de pedido que leva senha ou token não os escreve quando vira texto. */
@Tag("seguranca")
class PedidosSemSegredoNoTextoTest {

    private static final String SENHA = "test-senha-atual-de-teste-1";
    private static final String NOVA = "test-senha-nova-de-teste-22";
    private static final String TOKEN = "test-link-de-redefinicao";

    @Test
    void nao_deve_imprimir_a_senha_nem_o_token_no_corpo_do_pedido() {
        // prova: um log descuidado do corpo não leva o segredo · mata: o toString gerado do record; texto vazio
        assertThat(new DataExportPasswordRequest(SENHA).toString()).doesNotContain(SENHA);
        assertThat(new DeleteAccountRequest(SENHA).toString()).doesNotContain(SENHA);
        assertThat(new ChangePasswordRequest(SENHA, NOVA).toString()).doesNotContain(SENHA, NOVA);
        assertThat(new ResetPasswordRequest(TOKEN, NOVA).toString()).doesNotContain(TOKEN, NOVA);
        // um texto vazio também passaria acima
        assertThat(new DataExportPasswordRequest(SENHA).toString()).startsWith("DataExportPasswordRequest[");
    }
}
