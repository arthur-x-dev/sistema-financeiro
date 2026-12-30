package com.fintrack.transactions.domain.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.jpeg;
import static com.fintrack.testsupport.BytesDeAnexo.juntar;
import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static com.fintrack.testsupport.BytesDeAnexo.png;
import static com.fintrack.testsupport.BytesDeAnexo.texto;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** M-0057: o tipo sai dos bytes. Só PDF, PNG e JPEG inteiros. */
class AttachmentTypeTest {

    // prova: os três tipos e o Content-Type de cada um · mata: tipo trocado; «image/jpg»; só o PDF aceito
    @Test
    void deve_reconhecer_os_tres_tipos_pelos_bytes() {
        assertThat(AttachmentType.detect(pdf())).contains(AttachmentType.PDF);
        assertThat(AttachmentType.detect(png())).contains(AttachmentType.PNG);
        assertThat(AttachmentType.detect(jpeg())).contains(AttachmentType.JPEG);
        assertThat(AttachmentType.PDF.contentType()).isEqualTo("application/pdf");
        assertThat(AttachmentType.PNG.contentType()).isEqualTo("image/png");
        assertThat(AttachmentType.JPEG.contentType()).isEqualTo("image/jpeg");
    }

    // prova: sobra curta depois do fim não recusa a foto real · mata: exigir a marca nos últimos bytes exatos
    @Test
    void deve_aceitar_ate_1024_bytes_contados_desde_a_marca_do_fim() {
        byte[] sobra = new byte[512];
        assertThat(AttachmentType.detect(juntar(pdf(), sobra))).contains(AttachmentType.PDF);
        assertThat(AttachmentType.detect(juntar(png(), sobra))).contains(AttachmentType.PNG);
        assertThat(AttachmentType.detect(juntar(jpeg(), sobra))).contains(AttachmentType.JPEG);
    }

    // prova: a janela são os últimos 1024 bytes, contando a marca · mata: janela maior ou menor (1023, 1025, 2000)
    @Test
    void deve_contar_a_janela_exata_de_1024_bytes() {
        // o JPEG termina na marca de 2 bytes: com 1022 de sobra ela abre a janela, com 1023 fica fora
        assertThat(AttachmentType.detect(juntar(jpeg(), new byte[1022]))).contains(AttachmentType.JPEG);
        assertThat(AttachmentType.detect(juntar(jpeg(), new byte[1023]))).isEmpty();
    }

    static Stream<Arguments> recusados() {
        byte[] longe = new byte[2000];
        return Stream.of(
                Arguments.of("vazio", new byte[0]),
                Arguments.of("um byte", new byte[] {'%'}),
                Arguments.of("SVG", texto("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"/>")),
                Arguments.of("HTML", texto("<!doctype html><script>alert(1)</script>")),
                Arguments.of("PDF com lixo antes", juntar(texto("x"), pdf())),
                Arguments.of("HTML antes de um PDF", juntar(texto("<html>"), pdf())),
                Arguments.of("PDF sem o fim", texto("%PDF-1.7\n1 0 obj<<>>endobj\n")),
                Arguments.of("só o cabeçalho do PDF", texto("%PDF-")),
                Arguments.of("PNG truncado", Arrays.copyOf(png(), png().length - 4)),
                Arguments.of("só a assinatura do PNG", Arrays.copyOf(png(), 8)),
                Arguments.of("JPEG truncado", Arrays.copyOf(jpeg(), jpeg().length - 1)),
                Arguments.of("só o começo do JPEG", Arrays.copyOf(jpeg(), 3)),
                Arguments.of("começo do JPEG com o fim de um PDF", juntar(Arrays.copyOf(jpeg(), 3), pdf())),
                Arguments.of("fim do PDF longe demais", juntar(pdf(), longe)),
                Arguments.of("fim do PNG longe demais", juntar(png(), longe)),
                Arguments.of("fim do JPEG longe demais", juntar(jpeg(), longe)),
                Arguments.of("GIF", texto("GIF89a;")),
                Arguments.of("ZIP", new byte[] {'P', 'K', 3, 4, 0, 0, 0, 0}));
    }

    // prova: vazio, truncado, disfarçado e polyglot ficam fora · mata: procurar %PDF- em qualquer posição; olhar só o
    // começo; aceitar tipo desconhecido; índice negativo em arquivo curto
    @ParameterizedTest(name = "{0}")
    @MethodSource("recusados")
    void deve_recusar_o_que_nao_e_um_dos_tres_inteiro(String caso, byte[] bytes) {
        assertThat(AttachmentType.detect(bytes)).isEmpty();
    }
}
