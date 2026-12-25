package com.fintrack.shared.logging;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mascara dado pessoal e credencial em texto de log (ADR-0001 seção 2, "Logs"; LGPD). Função pura: o valor sensível
 * nunca sai e o resto do texto fica idêntico.
 *
 * <p>Esconde e-mail, CPF ({@code 000.000.000-00}) e número de cartão (16 ou mais dígitos em blocos de 4, com
 * espaço, hífen, ponto ou colados) onde quer que apareçam, e o valor depois das chaves {@code conta}, {@code numeroConta},
 * {@code token}, {@code accessToken}, {@code refreshToken}, {@code authorization} (com ou sem {@code Bearer}), {@code senha} e
 * {@code password}, seguidas de {@code =} ou {@code :}. A caixa da chave não importa e nada aqui depende do
 * locale do processo: as expressões usam só ASCII.
 *
 * <p>Um UUID inteiro (8-4-4-4-12 hexadecimal, sem letra nem dígito colado) não é cartão e sai como entrou, salvo
 * como valor de uma das chaves acima.
 */
public final class Mascaramento {

    /** Texto que substitui o valor sensível. */
    public static final String MASCARA = "[MASCARADO]";

    private static final Pattern CHAVE_SENSIVEL = Pattern.compile(
            "\\b(conta|numeroConta|token|accessToken|refreshToken|authorization|senha|password)\\b"
                    + "([\"']?\\s*[=:]\\s*)((?:Bearer\\s+)?)[\"']?[^\\s,;\"'&}\\])]+",
            Pattern.CASE_INSENSITIVE);

    /**
     * O e-mail só começa no início de um trecho de caracteres válidos ou onde o anterior terminou ({@code \G}). Sem
     * isso a busca recomeça em cada posição e leva tempo quadrático num trecho longo sem espaço.
     */
    private static final Pattern EMAIL = Pattern.compile(
            "(?:(?<![A-Za-z0-9._%+-])|\\G)[A-Za-z0-9._%+-]++@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private static final Pattern CPF = Pattern.compile("(?<!\\w)\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}(?!\\w)");

    private static final int TAMANHO_DO_BLOCO = 4;

    private static final int MINIMO_DE_DIGITOS_DO_CARTAO = 16;

    /**
     * Um grupo de dígitos colados que fecha em blocos de 4. Os grupos vizinhos são juntados em {@link #mascararCartao}
     * e não aqui: {@code (?:\d{4}[ -]?){3,}} usa recursão no {@code java.util.regex} e um texto longo estoura a pilha.
     */
    private static final Pattern GRUPO_DE_BLOCOS_DE_4 = Pattern.compile("(?<!\\w)(?:\\d{4})++(?!\\w)");

    private static final Pattern UUID = Pattern.compile(
            "(?<![A-Za-z0-9])[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}(?![A-Za-z0-9])");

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
        return mascararCartaoEntreUuids(saida);
    }

    /** Diz se um número inteiro com essa quantidade de dígitos tem a forma de um cartão, sem precisar escrevê-lo. */
    public static boolean temTamanhoDeCartao(long digitos) {
        return digitos >= MINIMO_DE_DIGITOS_DO_CARTAO && digitos % TAMANHO_DO_BLOCO == 0;
    }

    /** Procura cartão só nos trechos entre os UUIDs: assim o UUID não é cortado nem empresta dígitos a um cartão. */
    private static String mascararCartaoEntreUuids(String texto) {
        StringBuilder saida = new StringBuilder(texto.length());
        Matcher uuid = UUID.matcher(texto);
        int inicio = 0;
        while (uuid.find()) {
            saida.append(mascararCartao(texto.substring(inicio, uuid.start()))).append(uuid.group());
            inicio = uuid.end();
        }
        return saida.append(mascararCartao(texto.substring(inicio))).toString();
    }

    /** Junta os grupos separados por um só espaço, hífen ou ponto e mascara a sequência que chega a 16 dígitos. */
    private static String mascararCartao(String trecho) {
        StringBuilder saida = new StringBuilder(trecho.length());
        Matcher grupo = GRUPO_DE_BLOCOS_DE_4.matcher(trecho);
        int copiado = 0;
        boolean achou = grupo.find();
        while (achou) {
            int inicio = grupo.start();
            int fim = grupo.end();
            int digitos = fim - inicio;
            achou = grupo.find();
            while (achou && saoVizinhos(trecho, fim, grupo.start())) {
                fim = grupo.end();
                digitos += fim - grupo.start();
                achou = grupo.find();
            }
            if (temTamanhoDeCartao(digitos)) {
                saida.append(trecho, copiado, inicio).append(MASCARA);
                copiado = fim;
            }
        }
        return saida.append(trecho, copiado, trecho.length()).toString();
    }

    private static boolean saoVizinhos(String trecho, int fimDoAnterior, int inicioDoProximo) {
        char separador = trecho.charAt(fimDoAnterior);
        return inicioDoProximo == fimDoAnterior + 1 && (separador == ' ' || separador == '-' || separador == '.');
    }
}
