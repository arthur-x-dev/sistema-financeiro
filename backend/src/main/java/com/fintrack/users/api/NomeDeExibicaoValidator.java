package com.fintrack.users.api;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.Set;

class NomeDeExibicaoValidator implements ConstraintValidator<NomeDeExibicao, String> {

    private static final int MAXIMO = 100;

    /** Marcas e controles de direção: fazem um nome aparecer diferente do que é. */
    private static final Set<Integer> BIDI = Set.of(0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
            0x2066, 0x2067, 0x2068, 0x2069);

    @Override
    public boolean isValid(String nome, ConstraintValidatorContext contexto) {
        if (nome == null) {
            return true;
        }
        return nome.length() <= MAXIMO && nome.codePoints().noneMatch(NomeDeExibicaoValidator::proibido)
                && nome.codePoints().anyMatch(NomeDeExibicaoValidator::visivel);
    }

    private static boolean proibido(int c) {
        return switch (Character.getType(c)) {
            // surrogate que chega aqui está solto: o par já virou um caractere só
            case Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE -> true;
            default -> BIDI.contains(c);
        };
    }

    /** Os de formato ficam de fora: o ZWJ de um emoji composto é aceito, mas sozinho não se vê. */
    private static boolean visivel(int c) {
        return !Character.isSpaceChar(c) && Character.getType(c) != Character.FORMAT;
    }
}
