package com.fintrack.integrations.infrastructure.statement;

import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.statement.LineError;
import com.fintrack.shared.money.CurrencyCode;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Set;

/** O que os leitores de extrato têm em comum: codificação, tetos, texto, valor, data e id. */
final class Leitura {

    static final int MAXIMO_DE_BYTES = 5 * 1024 * 1024;
    static final int MAXIMO_DE_LINHAS = 20_000;
    static final int MAXIMO_POR_LINHA = 4_096;

    private static final int MAXIMO_DE_TEXTO = 100;
    private static final int PRIMEIRO_ANO = 1900;
    private static final LocalTime MEIO_DIA = LocalTime.NOON;
    /** O que cabe em {@code numeric(19,4)}. */
    private static final int MAXIMO_DE_INTEIROS = 15;
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    /** As duas listas repetem as do {@code @NomeDeExibicao}: inversores de escrita e letras que se desenham em branco. */
    private static final Set<Integer> BIDI = Set.of(0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E,
            0x2066, 0x2067, 0x2068, 0x2069);
    private static final Set<Integer> PREENCHEDORES = Set.of(0x115F, 0x1160, 0x2800, 0x3164, 0xFFA0);

    private Leitura() {
    }

    /**
     * UTF-8 quando os bytes são UTF-8 válido, senão windows-1252: o que o arquivo declara não decide. Sai o BOM, e todo
     * fim de linha vira {@code \n}.
     */
    static String decodificar(byte[] bytes) {
        if (bytes.length > MAXIMO_DE_BYTES) {
            throw new InvalidPayloadException(InvalidPayloadException.Reason.TOO_LARGE);
        }
        int inicio = inicioSemBom(bytes);
        String texto;
        try {
            texto = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(bytes, inicio, bytes.length - inicio)).toString();
        } catch (CharacterCodingException naoEUtf8) {
            // byte sem par no windows-1252 vira U+FFFD, sem exceção
            texto = new String(bytes, inicio, bytes.length - inicio, WINDOWS_1252);
        }
        return texto.replace("\r\n", "\n").replace('\r', '\n');
    }

    static int inicioSemBom(byte[] bytes) {
        boolean bom = bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB
                && bytes[2] == (byte) 0xBF;
        return bom ? 3 : 0;
    }

    /**
     * Controle, surrogate solto, inversor de escrita e espaço de qualquer tipo viram um espaço só; apara e corta em 100
     * sem partir par. Nulo quando não sobra nada visível.
     */
    static String limpar(String texto) {
        if (texto == null) {
            return null;
        }
        StringBuilder limpo = new StringBuilder();
        boolean espaco = false;
        for (int i = 0; i < texto.length() && limpo.length() <= MAXIMO_DE_TEXTO;) {
            int c = texto.codePointAt(i);
            i += Character.charCount(c);
            if (separa(c)) {
                espaco = !limpo.isEmpty();
                continue;
            }
            if (espaco) {
                limpo.append(' ');
                espaco = false;
            }
            limpo.appendCodePoint(c);
        }
        if (limpo.length() > MAXIMO_DE_TEXTO) {
            boolean parte = Character.isHighSurrogate(limpo.charAt(MAXIMO_DE_TEXTO - 1));
            limpo.setLength(parte ? MAXIMO_DE_TEXTO - 1 : MAXIMO_DE_TEXTO);
        }
        // o corte pode deixar um espaço no fim
        String aparado = limpo.toString().strip();
        return aparado.codePoints().anyMatch(Leitura::visivel) ? aparado : null;
    }

    private static boolean separa(int c) {
        return switch (Character.getType(c)) {
            case Character.CONTROL, Character.SURROGATE, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR,
                    Character.PARAGRAPH_SEPARATOR -> true;
            default -> BIDI.contains(c);
        };
    }

    private static boolean visivel(int c) {
        return switch (Character.getType(c)) {
            case Character.SPACE_SEPARATOR, Character.FORMAT, Character.NON_SPACING_MARK,
                    Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.PRIVATE_USE,
                    Character.UNASSIGNED -> false;
            default -> !PREENCHEDORES.contains(c);
        };
    }

    /** Um ou mais dígitos ASCII, e nada além deles. */
    static boolean soDigitos(String texto) {
        return !texto.isEmpty() && texto.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    /**
     * Valor nas casas da moeda, sem arredondar: casa além delas só se for zero. Os dois textos chegam só com dígitos, já
     * conferidos por quem chama. Tudo se decide no texto, em tempo linear, e o {@link BigDecimal} já nasce curto: criar
     * um de um texto longo, ou tirar os zeros dele, custa o quadrado do tamanho.
     */
    static BigDecimal valor(boolean negativo, String inteiros, String fracao, CurrencyCode moeda) {
        int inicio = 0;
        while (inicio < inteiros.length() && inteiros.charAt(inicio) == '0') {
            inicio++;
        }
        String casas = fracao == null ? "" : fracao;
        int fim = casas.length();
        while (fim > 0 && casas.charAt(fim - 1) == '0') {
            fim--;
        }
        if (inteiros.length() - inicio > MAXIMO_DE_INTEIROS || fim > moeda.decimalPlaces()) {
            throw new LinhaRecusada(LineError.Code.INVALID_AMOUNT);
        }
        // o zero na frente cobre a parte inteira que era só zeros
        BigDecimal nasCasas = new BigDecimal("0" + inteiros.substring(inicio) + "." + casas.substring(0, fim))
                .setScale(moeda.decimalPlaces());
        return negativo ? nasCasas.negate() : nasCasas;
    }

    /** Resolução estrita: 31 de fevereiro não existe. Os textos chegam só com dígitos. */
    static LocalDate dia(String ano, String mes, String diaDoMes) {
        try {
            LocalDate dia = LocalDate.of(Integer.parseInt(ano), Integer.parseInt(mes), Integer.parseInt(diaDoMes));
            if (dia.getYear() < PRIMEIRO_ANO) {
                throw new LinhaRecusada(LineError.Code.INVALID_DATE);
            }
            return dia;
        } catch (DateTimeException impossivel) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
    }

    /** Data sem hora é o meio-dia no fuso da pessoa. */
    static Instant meioDia(LocalDate dia, ZoneId fuso) {
        return dia.atTime(MEIO_DIA).atZone(fuso).toInstant();
    }

    /** SHA-256 em hexadecimal das partes, em UTF-8, separadas por {@code \0}. */
    static String id(String... partes) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(String.join("\0", partes).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException semSha256) {
            throw new IllegalStateException("SHA-256 indisponivel", semSha256);
        }
    }
}
