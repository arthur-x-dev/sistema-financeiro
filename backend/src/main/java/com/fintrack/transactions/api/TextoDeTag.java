package com.fintrack.transactions.api;

import com.fintrack.shared.web.NomeDeExibicaoValidator;
import java.text.Normalizer;

/**
 * O texto de uma tag, no corpo e no filtro: aparado e em NFC, de 1 a 40 {@code code points}, pela regra de visibilidade
 * do nome de exibição. A caixa fica como veio: quem diz que duas tags são iguais é o banco.
 */
final class TextoDeTag {

    static final int MAXIMO = 40;

    private static final NomeDeExibicaoValidator NOME = new NomeDeExibicaoValidator();

    private TextoDeTag() {
    }

    static String normalizar(String texto) {
        return Normalizer.normalize(texto.strip(), Normalizer.Form.NFC);
    }

    /** Recebe o texto já normalizado. */
    static boolean valido(String tag) {
        return tag.codePointCount(0, tag.length()) <= MAXIMO && NOME.isValid(tag, null);
    }
}
