package com.fintrack.shared.logging;

import java.util.regex.Pattern;

/**
 * Mascara dado pessoal e credencial em texto de log (ADR-0001 seção 2, "Logs"; LGPD). Função pura: o valor sensível
 * nunca sai e o resto do texto fica idêntico.
 *
 * <p>Esconde e-mail, CPF ({@code 000.000.000-00}) e número de cartão (16 dígitos, com espaço, hífen ou colado)
 * onde quer que apareçam, e o valor depois das chaves {@code conta}, {@code numeroConta}, {@code token},
 * {@code accessToken}, {@code refreshToken}, {@code authorization} (com ou sem {@code Bearer}), {@code senha} e
 * {@code password}, seguidas de {@code =} ou {@code :}. A caixa da chave não importa e nada aqui depende do
 * locale do processo: as expressões usam só ASCII.
 */
public final class Mascaramento {

    /** Texto que substitui o valor sensível. */
    public static final String MASCARA = "[MASCARADO]";

    private static final Pattern CHAVE_SENSIVEL = Pattern.compile(
            "\\b(conta|numeroConta|token|accessToken|refreshToken|authorization|senha|password)\\b"
                    + "([\"']?\\s*[=:]\\s*)((?:Bearer\\s+)?)[\"']?[^\\s,;\"'&}\\])]+",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private static final Pattern CPF = Pattern.compile("(?<!\\w)\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}(?!\\w)");

    private static final Pattern CARTAO = Pattern.compile("(?<!\\w)(?:\\d{4}[ -]?){3}\\d{4}(?!\\w)");

    private Mascaramento() {
    }

    /** Devolve o texto sem o dado sensível; {@code null} continua {@code null}. */
    public static String mascarar(String texto) {
        if (texto == null) {
            return null;
        }
        String saida = CHAVE_SENSIVEL.matcher(texto).replaceAll("$1$2$3" + MASCARA);
        saida = EMAIL.matcher(saida).replaceAll(MASCARA);
        saida = CPF.matcher(saida).replaceAll(MASCARA);
        return CARTAO.matcher(saida).replaceAll(MASCARA);
    }
}
