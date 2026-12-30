package com.fintrack.transactions.domain.attachments;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** M-0057: o nome enviado só serve para exibir. Ele é limpo, nunca recusado. */
class AttachmentNameTest {

    private static String limpo(String enviado) {
        return AttachmentName.clean(enviado, AttachmentType.PDF);
    }

    // prova: fica só o último pedaço · mata: não cortar no «/»; não cortar no «\»; cortar no primeiro em vez do último
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "../../etc/passwd|passwd", "C:\\Users\\ana\\nota.pdf|nota.pdf", "a/b\\c.pdf|c.pdf", "..\\..\\x.pdf|x.pdf",
        "nota.pdf|nota.pdf"})
    void deve_ficar_so_com_o_nome_sem_o_caminho(String enviado, String esperado) {
        assertThat(limpo(enviado)).isEqualTo(esperado);
    }

    // prova: nada que quebre cabeçalho, banco ou engane quem lê · mata: CR/LF ou U+0000 mantidos; inversor de direção;
    // surrogate solto (o Postgres troca por «?»)
    @Test
    void deve_tirar_controles_inversores_de_direcao_e_surrogate_solto() {
        assertThat(limpo("a\r\nX-Injetado: 1\u0000\t.pdf")).isEqualTo("aX-Injetado: 1.pdf");
        assertThat(limpo("nota\u202Efdp.exe\u2066\u200F.pdf")).isEqualTo("notafdp.exe.pdf");
        assertThat(limpo("a\uD800b.pdf")).isEqualTo("ab.pdf");
    }

    // prova: aspas e não ASCII são nome legítimo · mata: trocar por «_» o que o cabeçalho sabe codificar
    @Test
    void deve_manter_aspas_acentos_e_emoji() {
        assertThat(limpo("  recibo \"março\" ção \uD83E\uDDFE.pdf  ")).isEqualTo("recibo \"março\" ção \uD83E\uDDFE.pdf");
    }

    // prova: sem nome, um nome padrão com a extensão do tipo detectado · mata: nome vazio gravado; «..» gravado; NPE;
    // extensão do nome enviado
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"PDF|anexo.pdf", "PNG|anexo.png", "JPEG|anexo.jpg"})
    void deve_dar_um_nome_quando_nao_sobra_nenhum(AttachmentType tipo, String esperado) {
        for (String enviado : new String[] {null, "", "   ", ".", "..", "a/", "\r\n", "../.."}) {
            assertThat(AttachmentName.clean(enviado, tipo)).as("«%s»", enviado).isEqualTo(esperado);
        }
    }

    // prova: teto de 255 pontos de código, sem partir um par · mata: sem teto; corte por char no meio do surrogate
    @Test
    void deve_limitar_a_255_pontos_de_codigo() {
        assertThat(limpo("a".repeat(255))).hasSize(255);
        assertThat(limpo("a".repeat(256))).isEqualTo("a".repeat(255));
        assertThat(limpo("a".repeat(254) + "\uD83E\uDDFE" + "b")).isEqualTo("a".repeat(254) + "\uD83E\uDDFE");
    }
}
