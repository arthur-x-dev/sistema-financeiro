package com.fintrack.transactions.application;

/**
 * O texto que vem de fora é limpo e cortado, nunca recusado: um texto ruim não pode parar a sincronização. Controles,
 * inversores de escrita e espaços viram um espaço só, e o resultado sai aparado.
 */
final class TextoDoExtrato {

    private static final int MAXIMO = 100;

    private TextoDoExtrato() {
    }

    /** Até 100 caracteres, sem partir um par de surrogates; vazio se não sobrou nada. */
    static String limpar(String texto) {
        if (texto == null) {
            return "";
        }
        StringBuilder limpo = new StringBuilder();
        boolean espaco = false;
        int i = 0;
        // o que passa do corte não precisa ser lido
        while (i < texto.length() && limpo.length() <= MAXIMO) {
            int ponto = texto.codePointAt(i);
            i += Character.charCount(ponto);
            if (separa(ponto)) {
                espaco = !limpo.isEmpty();
                continue;
            }
            if (espaco) {
                limpo.append(' ');
                espaco = false;
            }
            limpo.appendCodePoint(ponto);
        }
        if (limpo.length() > MAXIMO) {
            int fim = Character.isHighSurrogate(limpo.charAt(MAXIMO - 1)) ? MAXIMO - 1 : MAXIMO;
            limpo.setLength(fim);
        }
        return limpo.toString().strip();
    }

    private static boolean separa(int ponto) {
        boolean inversor = ponto == 0x061C || ponto == 0x200E || ponto == 0x200F
                || ponto >= 0x202A && ponto <= 0x202E || ponto >= 0x2066 && ponto <= 0x2069;
        return inversor || Character.isWhitespace(ponto) || Character.isSpaceChar(ponto)
                || Character.isISOControl(ponto) || Character.getType(ponto) == Character.SURROGATE;
    }
}
