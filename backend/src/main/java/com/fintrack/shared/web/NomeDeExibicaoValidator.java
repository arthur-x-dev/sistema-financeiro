package com.fintrack.shared.web;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.Set;

public class NomeDeExibicaoValidator implements ConstraintValidator<NomeDeExibicao, String> {

    private static final int MAXIMO = 100;

    /** Marcas e controles de direção: fazem um nome aparecer diferente do que é. */
    private static final Set<Integer> BIDI = Set.of(0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
            0x2066, 0x2067, 0x2068, 0x2069);

    /** Letras do Hangul e padrão Braille que o Unicode chama de letra e símbolo, mas que se desenham em branco. */
    private static final Set<Integer> PREENCHEDORES = Set.of(0x115F, 0x1160, 0x2800, 0x3164, 0xFFA0);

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

    /** O que não conta aqui ainda é aceito ao lado de algo visível, como o acento de uma letra ou o ZWJ de um emoji. */
    private static boolean visivel(int c) {
        return switch (Character.getType(c)) {
            case Character.SPACE_SEPARATOR, Character.FORMAT, Character.NON_SPACING_MARK,
                    Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.PRIVATE_USE,
                    Character.UNASSIGNED -> false;
            default -> !PREENCHEDORES.contains(c);
        };
    }
}
