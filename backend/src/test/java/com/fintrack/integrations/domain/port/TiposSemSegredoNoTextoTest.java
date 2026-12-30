package com.fintrack.integrations.domain.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M-0059: credencial da conexão, token e endereço do handoff, cabeçalhos do webhook e o dado da pessoa (valor, saldo,
 * descrição, estabelecimento, nome e final da conta) não saem quando o objeto que os leva vira texto. A varredura por nome do {@code PedidosSemSegredoNoTextoTest} não alcança {@code value} nem
 * {@code url}.
 */
@Tag("seguranca")
class TiposSemSegredoNoTextoTest {

    private static final String SEGREDO = "test-credencial-da-conexao-9f3a";
    private static final String TOKEN = "test-token-do-widget-77b1";
    private static final Instant AGORA = Instant.parse("2026-12-30T12:00:00Z");

    @Test
    void nao_deve_imprimir_a_credencial_nem_o_que_a_carrega() {
        // prova: log de um objeto da porta não leva a credencial · mata: o toString gerado em qualquer um dos três
        ConnectionCredential credencial = new ConnectionCredential(SEGREDO);
        Handoff handoff = new Handoff(Handoff.Type.WIDGET, null, TOKEN, AGORA);

        assertThat(credencial.value()).isEqualTo(SEGREDO);
        assertThat(credencial.toString()).startsWith("ConnectionCredential").doesNotContain(SEGREDO, "9f3a");
        assertThat(String.valueOf(new ConnectionAccess("test-ref-1", credencial))).contains("test-ref-1")
                .doesNotContain(SEGREDO, "9f3a");
        assertThat(new ConnectionStart("test-ref-1", credencial, handoff).toString())
                .startsWith("ConnectionStart").doesNotContain(SEGREDO, TOKEN);
    }

    @Test
    void nao_deve_imprimir_o_token_nem_o_endereco_do_handoff() {
        // prova: o endereço de consentimento leva o token da sessão · mata: o toString gerado; esconder só o token
        String texto = new Handoff(Handoff.Type.REDIRECT, URI.create("https://exemplo.com/c?s=" + TOKEN), null, AGORA)
                .toString();

        assertThat(texto).contains("REDIRECT").doesNotContain(TOKEN, "exemplo.com");
        assertThat(new Handoff(Handoff.Type.WIDGET, null, TOKEN, AGORA).toString()).doesNotContain(TOKEN);
    }

    @Test
    void nao_deve_imprimir_o_valor_dos_cabecalhos_do_webhook() {
        // prova: assinatura e Authorization não vão a log · mata: o toString gerado do record
        assertThat(new WebhookHeaders(Map.of("Authorization", List.of(SEGREDO))).toString())
                .startsWith("WebhookHeaders").doesNotContain(SEGREDO);
    }

    private static ExternalTransaction transacao() {
        return new ExternalTransaction("test-tx-1", "test-conta-1", Money.of("98765.43", "BRL"),
                ExternalTransaction.Direction.DEBIT, ExternalTransaction.Status.POSTED, AGORA,
                "test-descricao-da-compra", "test-estabelecimento-da-esquina");
    }

    @Test
    void nao_deve_imprimir_valor_descricao_nem_estabelecimento_da_transacao() {
        // prova: valor e texto do extrato não vão a log, nem dentro de lista ou página · mata: o toString gerado; esconder
        // só o valor ou só a descrição; a página que imprime os campos dos itens por conta própria
        for (Object objeto : List.of(transacao(), List.of(transacao()),
                new TransactionPage(List.of(transacao()), new Cursor("test-cursor"), 0))) {
            assertThat(objeto.toString()).contains("test-tx-1")
                    .doesNotContain("98765", "test-descricao-da-compra", "test-estabelecimento-da-esquina");
        }
    }

    @Test
    void nao_deve_imprimir_saldo_nome_nem_final_da_conta() {
        // prova: saldo, nome e últimos 4 não vão a log · mata: o toString gerado; esconder só o saldo
        ExternalAccount conta = new ExternalAccount("test-conta-1", ExternalAccount.Type.CHECKING,
                "test-nome-da-conta", "7391", new CurrencyCode("BRL"), Money.of("-54321.09", "BRL"));

        for (Object objeto : List.of(conta, List.of(conta))) {
            assertThat(objeto.toString()).contains("test-conta-1")
                    .doesNotContain("54321", "test-nome-da-conta", "7391");
        }
    }

    @Test
    void deve_recusar_credencial_vazia_sem_repetir_o_valor() {
        // prova: falta de credencial é ausência do objeto · mata: credencial vazia ou em branco aceita
        assertThatThrownBy(() -> new ConnectionCredential("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ConnectionCredential(null))
                .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
    }
}
