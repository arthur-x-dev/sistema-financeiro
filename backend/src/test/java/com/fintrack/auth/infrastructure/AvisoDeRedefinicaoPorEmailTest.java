package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.notifications.application.port.in.Email;
import com.fintrack.testsupport.Mensagens;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;

/** M-0011, o e-mail da redefinição: o texto vem dos bundles e o link sai da base configurada, nunca do pedido. */
@Tag("seguranca")
class AvisoDeRedefinicaoPorEmailTest {

    private static final String BASE = "https://app.exemplo.com";
    private static final String DESTINO = "test-ana@exemplo.com";
    private static final String TOKEN = "test-token-do-link_123-abc";

    private final List<Email> enviados = new ArrayList<>();

    private static ResourceBundleMessageSource mensagens() {
        ResourceBundleMessageSource fonte = new ResourceBundleMessageSource();
        fonte.setBasename("messages");
        fonte.setDefaultEncoding("UTF-8");
        fonte.setFallbackToSystemLocale(false);
        return fonte;
    }

    private AvisoDeRedefinicaoPorEmail aviso(String base) {
        return new AvisoDeRedefinicaoPorEmail(enviados::add, mensagens(), base);
    }

    @ParameterizedTest
    @ValueSource(strings = {BASE, BASE + "/"})
    void deve_mandar_um_email_em_pt_br_com_o_link_no_fragmento_quando_a_base_e_valida(String base) {
        // prova: o token vai no fragmento, que não chega a servidor nem a Referer · mata: query string; barra dupla;
        // texto solto em vez de chave; token fora do link
        aviso(base).enviar(DESTINO, TOKEN);

        assertThat(enviados).hasSize(1);
        Email email = enviados.get(0);
        assertThat(email.to()).isEqualTo(DESTINO);
        assertThat(email.subject()).isEqualTo(Mensagens.ptBr("email.redefinicao.assunto"));
        assertThat(email.body()).containsOnlyOnce(BASE + "/redefinir-senha#token=" + TOKEN).containsOnlyOnce(TOKEN)
                .contains("30 minutos").doesNotContain("{0}");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "app.exemplo.com", "localhost:8088", "ftp://app.exemplo.com",
        "javascript:alert(1)", "https://app.exemplo.com?x=1", "https://app.exemplo.com#x", "https://"})
    void deve_recusar_a_partida_dizendo_a_variavel_quando_a_base_nao_serve(String base) {
        // prova: link quebrado aparece na partida, não na caixa do usuário · mata: aceitar qualquer texto
        assertThatThrownBy(() -> aviso(base)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FINTRACK_APP_BASE_URL");
    }

    @Test
    void deve_omitir_destinatario_e_corpo_no_toString_do_email() {
        // prova: o corpo leva o token; não vai a log · mata: toString padrão do record
        assertThat(new Email(DESTINO, "test-assunto", "test-corpo " + TOKEN).toString()).startsWith("Email")
                .doesNotContain(DESTINO).doesNotContain(TOKEN);
    }
}
