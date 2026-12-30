package com.fintrack.testsupport;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/** M-0057: os menores arquivos de cada tipo aceito, gerados no teste; nada binário no repositório. */
public final class BytesDeAnexo {

    private static final byte[] PNG = HexFormat.of().parseHex("89504e470d0a1a0a0000000d4948445200000001000000010806"
            + "0000001f15c4890000000a49444154789c63000100000500010d0a2db40000000049454e44ae426082");
    private static final byte[] JPEG = HexFormat.of().parseHex("ffd8ffe000104a46494600010100000100010000ffd9");

    private BytesDeAnexo() {
    }

    public static byte[] pdf() {
        return texto("%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n");
    }

    public static byte[] png() {
        return PNG.clone();
    }

    public static byte[] jpeg() {
        return JPEG.clone();
    }

    /** Um PDF válido com exatamente {@code tamanho} bytes. */
    public static byte[] pdfDe(int tamanho) {
        byte[] cheio = new byte[tamanho];
        java.util.Arrays.fill(cheio, (byte) ' ');
        byte[] comeco = texto("%PDF-1.7\n");
        byte[] fim = texto("\n%%EOF\n");
        System.arraycopy(comeco, 0, cheio, 0, comeco.length);
        System.arraycopy(fim, 0, cheio, tamanho - fim.length, fim.length);
        return cheio;
    }

    public static byte[] texto(String texto) {
        return texto.getBytes(StandardCharsets.ISO_8859_1);
    }

    public static byte[] juntar(byte[]... pedacos) {
        ByteArrayOutputStream tudo = new ByteArrayOutputStream();
        for (byte[] pedaco : pedacos) {
            tudo.writeBytes(pedaco);
        }
        return tudo.toByteArray();
    }
}
