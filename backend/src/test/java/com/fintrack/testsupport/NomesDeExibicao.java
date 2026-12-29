package com.fintrack.testsupport;

import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Os nomes da regra do {@code displayName} (M-0012 e M-0043). Uma lista só para o cadastro e para o
 * {@code PATCH /users/me}: é o que prova que as duas rotas recusam e aceitam o mesmo.
 */
public final class NomesDeExibicao {

    private NomesDeExibicao() {
    }

    /** Vazio, longo, com controle, quebra de linha, inversor de escrita ou sem nada que se desenhe. */
    public static Stream<String> invalidos() {
        return Stream.of("", "   ", "a".repeat(101), "Ana" + c(0), "Ana\nBia", "Ana\tBia", "Ana" + c(0x7F),
                "Ana" + c(0x85), "Ana" + c(0x202E) + "gpj.exe", "Ana" + c(0x2066), "Ana" + c(0x200F),
                "Ana" + c(0x061C), "Ana" + c(0x2028) + "Bia", "Ana" + (char) 0xD800, (char) 0xDC00 + "Ana",
                c(0xA0) + c(0xA0), c(0x200B) + c(0x200D), c(0x3000),
                // 51 emojis são 102 unidades UTF-16: o teto conta como o maxLength sempre contou
                c(0x1F600).repeat(51));
    }

    /** Só caracteres que não se desenham: preenchedores, marca solta (Mn, Mc, Me), uso privado e não atribuído. */
    public static Stream<String> emBranco() {
        return IntStream.of(0x3164, 0x115F, 0x1160, 0xFFA0, 0x2800, 0x034F, 0xFE0F, 0x0903, 0x20DD, 0xE000, 0x0378)
                .mapToObj(Character::toString);
    }

    /** O que não se desenha continua aceito ao lado do que se desenha. */
    public static Stream<String> comAcompanhante() {
        return Stream.of("e" + c(0x0301), "Jose" + c(0x0301), c(0x2764) + c(0xFE0F), "Ana" + c(0x3164),
                "Ana" + c(0x2800) + "Bia", "A" + c(0xE000));
    }

    /** Nomes legítimos, gravados como vieram. */
    public static Stream<String> validos() {
        return Stream.of("A", "a".repeat(100), "Ana D'Ávila-Souza Jr.", "José  da Silva",
                c(0x1F469) + c(0x200D) + c(0x1F4BB), c(0x1F600).repeat(50), "علي", "<b>Ana</b>");
    }

    private static String c(int ponto) {
        return Character.toString(ponto);
    }
}
