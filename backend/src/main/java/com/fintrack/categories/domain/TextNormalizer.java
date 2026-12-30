package com.fintrack.categories.domain;

import java.text.Normalizer;
import java.util.Locale;

/**
 * O texto que as regras comparam: minúsculas sem depender da máquina, sem acento, qualquer sequência de espaços vira um
 * só, aparado. Aplicar duas vezes dá o mesmo que uma.
 */
public final class TextNormalizer {

    /** O «próxima linha» é controle para o Unicode do Java, mas separa palavras. */
    private static final int PROXIMA_LINHA = 0x85;

    private TextNormalizer() {
    }

    public static String normalize(String texto) {
        // decompõe antes de baixar a caixa: o «İ» vira «I» mais um ponto, que sai com as outras marcas
        String minusculo = Normalizer.normalize(texto, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        StringBuilder sem = new StringBuilder(minusculo.length());
        boolean espaco = false;
        for (int c : Normalizer.normalize(minusculo, Normalizer.Form.NFD).codePoints().toArray()) {
            if (Character.getType(c) == Character.NON_SPACING_MARK) {
                continue;
            }
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == PROXIMA_LINHA) {
                espaco = !sem.isEmpty();
                continue;
            }
            if (espaco) {
                sem.append(' ');
                espaco = false;
            }
            // o sigma do fim de palavra é a mesma letra: o padrão pode ser só um pedaço dela
            sem.appendCodePoint(c == 'ς' ? 'σ' : c);
        }
        // recompõe o que não é acento, como o hangul
        return Normalizer.normalize(sem, Normalizer.Form.NFC);
    }
}
