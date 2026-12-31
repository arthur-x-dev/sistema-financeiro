package com.fintrack.accounts.application;

import com.fintrack.shared.web.NomeDeExibicaoValidator;

/**
 * O nome que vem do banco é limpo e cortado, nunca recusado: um nome ruim não pode parar a sincronização. O que sai
 * daqui passa na mesma regra do nome que a pessoa digita.
 */
final class NomeDoBanco {

    private static final int MAXIMO = 100;
    private static final String PADRAO = "Conta conectada";
    private static final NomeDeExibicaoValidator REGRA = new NomeDeExibicaoValidator();

    private NomeDoBanco() {
    }

    static String limpar(String doBanco) {
        StringBuilder limpo = new StringBuilder();
        if (doBanco != null) {
            doBanco.codePoints().filter(NomeDoBanco::aceito).forEach(limpo::appendCodePoint);
        }
        String nome = limpo.toString().strip();
        if (nome.length() > MAXIMO) {
            // o corte não parte um par de surrogates
            int fim = Character.isHighSurrogate(nome.charAt(MAXIMO - 1)) ? MAXIMO - 1 : MAXIMO;
            nome = nome.substring(0, fim).strip();
        }
        return REGRA.isValid(nome, null) ? nome : PADRAO;
    }

    /** Fora os controles, as quebras de linha, os inversores de direção e o surrogate sem par. */
    private static boolean aceito(int ponto) {
        boolean inversor = ponto == 0x061C || ponto == 0x200E || ponto == 0x200F
                || ponto >= 0x202A && ponto <= 0x202E || ponto >= 0x2066 && ponto <= 0x2069;
        return !inversor && switch (Character.getType(ponto)) {
            case Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                    Character.SURROGATE -> false;
            default -> true;
        };
    }
}
