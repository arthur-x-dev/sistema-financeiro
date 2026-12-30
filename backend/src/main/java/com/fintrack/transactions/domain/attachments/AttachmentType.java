package com.fintrack.transactions.domain.attachments;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Os três tipos aceitos como comprovante, reconhecidos só pelos bytes: a assinatura no começo e a marca de fim nos
 * últimos 1024 bytes (arquivo truncado fica de fora).
 */
public enum AttachmentType {

    PDF("application/pdf", ascii("%PDF-"), ascii("%%EOF")),
    PNG("image/png", hex("89504e470d0a1a0a"), hex("0000000049454e44ae426082")),
    JPEG("image/jpeg", hex("ffd8ff"), hex("ffd9"));

    private static final int JANELA_DO_FIM = 1024;

    private final String contentType;
    private final byte[] comeco;
    private final byte[] fim;

    AttachmentType(String contentType, byte[] comeco, byte[] fim) {
        this.contentType = contentType;
        this.comeco = comeco;
        this.fim = fim;
    }

    public String contentType() {
        return contentType;
    }

    public static Optional<AttachmentType> detect(byte[] bytes) {
        return Arrays.stream(values()).filter(tipo -> tipo.comecaEm(bytes, 0) && tipo.termina(bytes)).findFirst();
    }

    private boolean comecaEm(byte[] bytes, int posicao) {
        return bytes.length >= posicao + comeco.length
                && Arrays.equals(bytes, posicao, posicao + comeco.length, comeco, 0, comeco.length);
    }

    private boolean termina(byte[] bytes) {
        int primeiro = Math.max(comeco.length, bytes.length - JANELA_DO_FIM);
        for (int i = bytes.length - fim.length; i >= primeiro; i--) {
            if (Arrays.equals(bytes, i, i + fim.length, fim, 0, fim.length)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] ascii(String texto) {
        return texto.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] hex(String texto) {
        return HexFormat.of().parseHex(texto);
    }
}
