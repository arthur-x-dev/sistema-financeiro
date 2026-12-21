package com.fintrack.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.ChavesDeTeste;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * O HMAC do IP (ADR-0001 seção 8, "IP só como hash"): HMAC-SHA256, chave = bytes UTF-8 do texto da variável, mensagem =
 * bytes UTF-8 do IP como chegou. Os vetores abaixo foram calculados FORA do código de produção (Python, {@code hmac}).
 */
class IpHmacTest {

    private static final String CHAVE = ChavesDeTeste.AUDITORIA_IP_HMAC;

    @Test
    void deve_bater_com_o_vetor_conhecido_quando_o_ip_e_ipv4() {
        // dado
        IpHmac hmac = new IpHmac(CHAVE);

        // quando
        byte[] resultado = hmac.de("203.0.113.7");

        // então
        assertThat(HexFormat.of().formatHex(resultado))
                .isEqualTo("e062c679de48dbf153915ecd4356d063e484b18b32a9d3d8849a7f268c2dd758");
    }

    @Test
    void deve_bater_com_o_vetor_conhecido_quando_o_ip_e_ipv6() {
        assertThat(HexFormat.of().formatHex(new IpHmac(CHAVE).de("2001:db8::1")))
                .isEqualTo("f76602dccfb6d5580c2368837d3142d1511502e6d0e7e7b6d5d109527ee74b70");
    }

    @Test
    void deve_mudar_o_hash_quando_a_chave_muda() {
        // dado
        byte[] a = new IpHmac(CHAVE).de("203.0.113.7");

        // quando
        byte[] b = new IpHmac(CHAVE + "-outra").de("203.0.113.7");

        // então: quem só tem a tabela não refaz o hash sem a chave
        assertThat(a).isNotEqualTo(b).hasSize(32);
    }

    @Test
    void deve_nao_conter_o_ip_em_claro_quando_o_hash_e_visto_em_texto() {
        // quando
        byte[] resultado = new IpHmac(CHAVE).de("203.0.113.7");

        // então
        assertThat(new String(resultado, StandardCharsets.ISO_8859_1)).doesNotContain("203.0.113.7");
        assertThat(HexFormat.of().formatHex(resultado)).doesNotContain("203.0.113.7");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "test-curta", "test-xxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void deve_recusar_a_chave_quando_ela_esta_vazia_em_branco_ou_tem_menos_de_32_caracteres(String chave) {
        assertThat(chave.length()).isLessThan(32);
        assertThatThrownBy(() -> new IpHmac(chave)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_recusar_a_chave_nula() {
        assertThatThrownBy(() -> new IpHmac(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_aceitar_a_chave_com_exatamente_32_caracteres() {
        // limite inferior do contrato: 32 passa (a de 31 acima não)
        assertThat(new IpHmac("test-xxxxxxxxxxxxxxxxxxxxxxxxxxx").de("203.0.113.7")).hasSize(32);
    }
}
