package com.fintrack.integrations.infrastructure.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.integrations.domain.port.UnreadableCredentialException;
import java.util.Arrays;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;
import net.jqwik.api.constraints.IntRange;

/** M-0059, ADR-0002 B13: ida e volta de qualquer texto; adulteração e corte em qualquer ponto são recusados. */
@Tag("propriedade")
class CredentialCipherPropriedadeTest {

    private final CredentialCipher cofre = new AesGcmCredentialCipher("k1:" + ChavesDeCifra.nova(), "k1");

    @Provide
    Arbitrary<String> textos() {
        // sem meia surrogate: não é texto e não tem forma em UTF-8
        return Arbitraries.strings().all().ofMinLength(1).ofMaxLength(512)
                .filter(t -> !t.isBlank() && t.codePoints().noneMatch(c -> c >= 0xD800 && c <= 0xDFFF));
    }

    @Property
    void deve_voltar_ao_texto_para_qualquer_credencial_e_conexao(@ForAll("textos") String texto,
            @ForAll long alta, @ForAll long baixa) {
        // prova: ida e volta · mata: perda de byte, limite de tamanho, id lido pela metade
        UUID id = new UUID(alta, baixa);

        assertThat(cofre.decrypt(id, cofre.encrypt(id, new ConnectionCredential(texto))).value()).isEqualTo(texto);
    }

    @Property
    void nao_deve_abrir_com_um_bit_trocado_em_qualquer_posicao(@ForAll("textos") String texto,
            @ForAll @IntRange(min = 0, max = 100_000) int posicao, @ForAll @IntRange(min = 0, max = 7) int bit) {
        // prova: cifra autenticada, byte a byte · mata: CTR sem etiqueta; versão ou nonce fora da conferência
        UUID id = UUID.randomUUID();
        byte[] dados = cofre.encrypt(id, new ConnectionCredential(texto)).data().clone();
        dados[posicao % dados.length] ^= (byte) (1 << bit);

        assertThatThrownBy(() -> cofre.decrypt(id, new EncryptedCredential("k1", dados)))
                .isInstanceOf(UnreadableCredentialException.class);
    }

    @Property
    void nao_deve_abrir_cortado_nem_com_byte_a_mais(@ForAll("textos") String texto,
            @ForAll @IntRange(min = 0, max = 100_000) int corte) {
        // prova: tamanho errado é recusa, e não exceção de índice · mata: leitura do nonce sem conferir o tamanho
        // (ArrayIndexOutOfBounds); doFinal parcial
        UUID id = UUID.randomUUID();
        byte[] dados = cofre.encrypt(id, new ConnectionCredential(texto)).data();

        for (byte[] ruim : new byte[][] {Arrays.copyOf(dados, corte % dados.length),
                Arrays.copyOf(dados, dados.length + 1)}) {
            assertThatThrownBy(() -> cofre.decrypt(id, new EncryptedCredential("k1", ruim)))
                    .isInstanceOf(UnreadableCredentialException.class);
        }
    }
}
