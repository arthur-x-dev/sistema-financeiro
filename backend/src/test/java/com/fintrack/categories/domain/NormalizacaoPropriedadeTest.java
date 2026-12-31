package com.fintrack.categories.domain;

import static org.assertj.core.api.Assertions.assertThat;

// M-0066: o normalizador mudou para shared.text; os casos são os mesmos
import com.fintrack.shared.text.TextNormalizer;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * M-0051, ADR-0002 4.1: o texto que as regras comparam. A suíte roda em locale turco: maiúscula sem {@code Locale.ROOT}
 * aparece aqui.
 */
@Tag("propriedade")
class NormalizacaoPropriedadeTest {

    /** Os espaços que um extrato ou um teclado produzem; só o comum sobra. */
    private static final String ESPACOS = " \t\n\r\u00a0\u2003\u2028\u3000";

    @Provide
    Arbitrary<String> textos() {
        Arbitrary<String> pedaco = Arbitraries.oneOf(
                Arbitraries.strings().ofMaxLength(3),
                Arbitraries.of("I", "İ", "ı", "É", "ç", "Ã", "e\u0301", "\u0301", "\u0345", "Σ", "ς", "ẞ", "Å", "\u212b",
                        "Ω", "\u2126", "ϒ", "𝐀", "한", "ﬁ", "%", "_", "\\", "*"),
                Arbitraries.strings().withChars(ESPACOS.toCharArray()).ofMinLength(1).ofMaxLength(3));
        return pedaco.list().ofMaxSize(12).map(l -> String.join("", l));
    }

    @Property
    void deve_ser_idempotente(@ForAll("textos") String texto) {
        // prova: n(n(x)) = n(x) · mata: tirar o acento antes de baixar a caixa (o «İ» baixa para «i» com ponto solto);
        // aparar antes de tirar as marcas
        String uma = TextNormalizer.normalize(texto);

        assertThat(TextNormalizer.normalize(uma)).isEqualTo(uma);
    }

    @Property
    void deve_sobrar_so_minuscula_sem_acento_e_com_espaco_unico(@ForAll("textos") String texto) {
        // prova: a forma prometida · mata: cada uma das três conversões ausente; «\s» só do ASCII
        String n = TextNormalizer.normalize(texto);

        assertThat(n).isEqualTo(n.toLowerCase(Locale.ROOT));
        assertThat(Normalizer.normalize(n, Normalizer.Form.NFD).codePoints()
                .filter(c -> Character.getType(c) == Character.NON_SPACING_MARK)).isEmpty();
        assertThat(n.chars().filter(c -> c != ' ' && ESPACOS.indexOf(c) >= 0)).isEmpty();
        assertThat(n).doesNotContain("  ").doesNotStartWith(" ").doesNotEndWith(" ");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
        "  PADARIA   do   Zé |padaria do ze",
        "ISTAMBUL I İ|istambul i i",
        "Ação\u00a0Ç\u2003NÚMERO\u3000UM|acao c numero um",
        "Cafe\u0301 São João|cafe sao joao",
        "UBER *TRIP-SP 100% a_b c\\d|uber *trip-sp 100% a_b c\\d"})
    void deve_normalizar_os_casos_conhecidos(String entrada, String esperado) {
        // prova: «I» vira «i» no locale turco; acento composto e solto; pontuação fica · mata: toLowerCase() sem
        // Locale.ROOT; só NFC (o composto passa com acento); tirar tudo o que não é letra
        assertThat(TextNormalizer.normalize(entrada)).isEqualTo(esperado);
    }

    @Test
    void deve_esvaziar_o_que_so_tem_espaco_e_acento_solto() {
        // prova: o que a regra tem de recusar normaliza para vazio · mata: marca solta contando como caractere
        for (String vazio : List.of("", "   ", "\t\n\u00a0", "\u0301 \u0301")) {
            assertThat(TextNormalizer.normalize(vazio)).as("«%s»", vazio).isEmpty();
        }
    }

    @Test
    void deve_tratar_o_sigma_final_como_o_do_meio() {
        // prova: o pedaço de uma palavra casa com o fim dela · mata: «ς» mantido
        assertThat(TextNormalizer.normalize("\u039f\u0394\u039f\u03a3")).isEqualTo("\u03bf\u03b4\u03bf\u03c3");
        assertThat(TextNormalizer.normalize("\u03bf\u03c2")).isEqualTo("\u03bf\u03c3");
    }

    @Test
    void deve_separar_palavras_no_proxima_linha() {
        // prova: U+0085 é espaço · mata: controle que cola as palavras
        assertThat(TextNormalizer.normalize("um\u0085dois")).isEqualTo("um dois");
    }

    @Test
    void deve_devolver_o_hangul_composto() {
        // prova: o que não é acento volta inteiro · mata: sem o NFC do fim (uma sílaba vira três caracteres)
        assertThat(TextNormalizer.normalize("\ud55c\uae00")).isEqualTo("\ud55c\uae00");
    }
}
