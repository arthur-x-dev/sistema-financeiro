package com.fintrack.transactions.domain.attachments;

/**
 * O nome enviado só serve para exibir: é limpo, nunca recusado, e jamais vira caminho no disco.
 */
public final class AttachmentName {

    private static final int TETO_DE_PONTOS = 255;

    private AttachmentName() {
    }

    public static String clean(String enviado, AttachmentType tipo) {
        String nome = enviado == null ? "" : enviado;
        nome = nome.substring(Math.max(nome.lastIndexOf('/'), nome.lastIndexOf('\\')) + 1);
        StringBuilder limpo = new StringBuilder();
        nome.codePoints().filter(AttachmentName::aceito).forEach(limpo::appendCodePoint);
        String texto = limpo.toString().strip();
        if (texto.codePointCount(0, texto.length()) > TETO_DE_PONTOS) {
            texto = texto.substring(0, texto.offsetByCodePoints(0, TETO_DE_PONTOS)).strip();
        }
        return texto.isEmpty() || texto.equals(".") || texto.equals("..") ? padrao(tipo) : texto;
    }

    /** Fora os controles (CR e LF entre eles), os inversores de direção e o surrogate sem par. */
    private static boolean aceito(int ponto) {
        boolean inversor = ponto == 0x061C || ponto == 0x200E || ponto == 0x200F
                || ponto >= 0x202A && ponto <= 0x202E || ponto >= 0x2066 && ponto <= 0x2069;
        return !Character.isISOControl(ponto) && !inversor && Character.getType(ponto) != Character.SURROGATE;
    }

    private static String padrao(AttachmentType tipo) {
        return switch (tipo) {
            case PDF -> "anexo.pdf";
            case PNG -> "anexo.png";
            case JPEG -> "anexo.jpg";
        };
    }
}
