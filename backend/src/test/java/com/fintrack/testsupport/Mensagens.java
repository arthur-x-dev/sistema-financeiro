package com.fintrack.testsupport;

import java.util.Locale;
import java.util.ResourceBundle;

/**
 * Lê os textos de {@code messages*.properties} (UTF-8) direto do classpath, para o teste comparar a resposta da
 * aplicação com o que a chave diz, sem fixar a redação no teste.
 */
public final class Mensagens {

    public static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private Mensagens() {
    }

    /** Texto da chave no bundle pt-BR, sem cair no locale do sistema (a suíte roda com {@code user.language=tr}). */
    public static String ptBr(String chave) {
        ResourceBundle bundle = ResourceBundle.getBundle("messages", PT_BR,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        return bundle.getString(chave);
    }
}
