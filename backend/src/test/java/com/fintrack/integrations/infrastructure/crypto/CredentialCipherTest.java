package com.fintrack.integrations.infrastructure.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.integrations.domain.port.UnreadableCredentialException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * M-0059, ADR-0001 seção 5 («Criptografia em repouso») e ADR-0002 B13. Formato gravado:
 * {@code 0x01 || nonce(12) || cifrado+etiqueta(16)}; dado autenticado:
 * {@code 0x01 || kid em UTF-8 || 0x00 || os 16 bytes do id da conexão}.
 */
@Tag("seguranca")
@ExtendWith(OutputCaptureExtension.class)
class CredentialCipherTest {

    private static final ConnectionCredential CREDENCIAL = new ConnectionCredential("test-credencial-ção-4d1c");
    private static final UUID CONEXAO = UUID.fromString("0190f2a0-1111-7000-8000-000000000001");
    private static final UUID OUTRA = UUID.fromString("0190f2a0-1111-7000-8000-000000000002");

    private final String chave = ChavesDeCifra.nova();
    private final CredentialCipher cofre = new AesGcmCredentialCipher("k1:" + chave, "k1");

    @Test
    void deve_abrir_o_que_fechou_quando_o_id_e_o_da_mesma_conexao() {
        // prova: ida e volta, com acento · mata: cifrar com um charset e ler com outro; guardar o texto claro
        EncryptedCredential fechado = cofre.encrypt(CONEXAO, CREDENCIAL);

        assertThat(cofre.decrypt(CONEXAO, fechado).value()).isEqualTo(CREDENCIAL.value());
        assertThat(fechado.kid()).isEqualTo("k1");
        assertThat(new String(fechado.data(), StandardCharsets.UTF_8)).doesNotContain("test-credencial", "4d1c");
    }

    @Test
    void nao_deve_abrir_com_o_id_de_outra_conexao() {
        // prova: cifrado copiado para outra linha não abre · mata: id fora do dado autenticado
        EncryptedCredential fechado = cofre.encrypt(CONEXAO, CREDENCIAL);

        assertThatThrownBy(() -> cofre.decrypt(OUTRA, fechado)).isInstanceOf(UnreadableCredentialException.class);
    }

    @Test
    void nao_deve_abrir_quando_o_kid_da_linha_foi_trocado() {
        // prova: o kid entra como dado autenticado (a mesma chave sob outro nome, em outra configuração) · mata: kid
        // fora do dado autenticado
        EncryptedCredential fechado = cofre.encrypt(CONEXAO, CREDENCIAL);
        CredentialCipher renomeado = new AesGcmCredentialCipher("k2:" + chave, "k2");

        assertThatThrownBy(() -> renomeado.decrypt(CONEXAO, new EncryptedCredential("k2", fechado.data())))
                .isInstanceOf(UnreadableCredentialException.class);
    }

    @Test
    void deve_gravar_aes_256_gcm_no_formato_combinado() throws GeneralSecurityException {
        // prova: cifra autenticada, nonce de 96 bits, etiqueta de 128, versão 1 e o dado associado, abrindo só com o JDK
        // · mata: CBC ou CTR; etiqueta curta; nonce de 16 bytes; dado associado em outra ordem ou sem separador
        byte[] material = ChavesDeCifra.bytes(32);
        byte[] dados = new AesGcmCredentialCipher("k-2026:" + ChavesDeCifra.base64(material), "k-2026")
                .encrypt(CONEXAO, CREDENCIAL).data();
        byte[] claro = CREDENCIAL.value().getBytes(StandardCharsets.UTF_8);

        assertThat(dados).hasSize(1 + 12 + claro.length + 16);
        assertThat(dados[0]).isEqualTo((byte) 1);
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.DECRYPT_MODE, new SecretKeySpec(material, "AES"),
                new GCMParameterSpec(128, Arrays.copyOfRange(dados, 1, 13)));
        byte[] kid = "k-2026".getBytes(StandardCharsets.UTF_8);
        gcm.updateAAD(ByteBuffer.allocate(1 + kid.length + 1 + 16).put((byte) 1).put(kid).put((byte) 0)
                .putLong(CONEXAO.getMostSignificantBits()).putLong(CONEXAO.getLeastSignificantBits()).array());
        assertThat(gcm.doFinal(dados, 13, dados.length - 13)).isEqualTo(claro);
    }

    @Test
    void deve_sortear_um_nonce_novo_a_cada_gravacao_inclusive_entre_instancias() {
        // prova: nonce repetido quebra o GCM (ADR-0002, B13: 10 000) · mata: nonce fixo, derivado do id da conexão ou do texto, ou contador
        // que recomeça com a aplicação
        Set<String> nonces = new HashSet<>();
        for (int i = 0; i < 5_000; i++) {
            byte[] dados = new AesGcmCredentialCipher("k1:" + chave, "k1").encrypt(CONEXAO, CREDENCIAL).data();
            nonces.add(HexFormat.of().formatHex(dados, 1, 13));
            nonces.add(HexFormat.of().formatHex(cofre.encrypt(CONEXAO, CREDENCIAL).data(), 1, 13));
        }

        assertThat(nonces).hasSize(10_000);
        // prova: os 96 bits são sorteados · mata: só parte do nonce aleatória, com o resto fixo
        for (int posicao = 0; posicao < 12; posicao++) {
            int inicio = 2 * posicao;
            assertThat(nonces.stream().map(n -> n.substring(inicio, inicio + 2)).distinct().count())
                    .as("valores no byte %d do nonce", posicao).isGreaterThan(200);
        }
    }

    @Test
    void deve_abrir_cada_um_o_seu_quando_varias_threads_usam_o_mesmo_cofre() {
        // prova: o cofre é um só para a aplicação · mata: `Cipher` ou buffer guardado em campo
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<CompletableFuture<Void>> tarefas = IntStream.range(0, 4_000).mapToObj(i -> CompletableFuture.runAsync(
                    () -> {
                        UUID id = new UUID(i, ~i);
                        ConnectionCredential propria = new ConnectionCredential("test-credencial-" + i);
                        assertThat(cofre.decrypt(id, cofre.encrypt(id, propria)).value()).isEqualTo(propria.value());
                    }, threads)).toList();
            CompletableFuture.allOf(tarefas.toArray(CompletableFuture[]::new)).join();
        }
    }

    @Test
    void nao_deve_abrir_sob_a_ativa_o_que_foi_gravado_com_um_kid_retirado() {
        // prova: o kid da linha manda, mesmo que a mesma chave siga sob outro nome · mata: `getOrDefault` com a ativa
        // para kid desconhecido; kid da linha ignorado na leitura
        EncryptedCredential retirado = new AesGcmCredentialCipher("k9:" + chave, "k9").encrypt(CONEXAO, CREDENCIAL);

        assertThatThrownBy(() -> cofre.decrypt(CONEXAO, retirado)).isInstanceOf(UnreadableCredentialException.class);
    }

    @Test
    void nao_deve_levar_segredo_no_erro_quando_falta_um_argumento() {
        // prova: nulo também não vaza · mata: mensagem montada com a credencial, o cifrado ou a chave
        EncryptedCredential fechado = cofre.encrypt(CONEXAO, CREDENCIAL);

        assertThatThrownBy(() -> cofre.decrypt(CONEXAO, new EncryptedCredential("k1", null)))
                .isInstanceOf(UnreadableCredentialException.class);
        for (ThrowingCallable chamada : List.<ThrowingCallable>of(() -> cofre.encrypt(CONEXAO, null),
                () -> cofre.encrypt(null, CREDENCIAL), () -> cofre.decrypt(null, fechado),
                () -> cofre.decrypt(CONEXAO, null))) {
            Throwable erro = catchThrowable(chamada);
            assertThat(erro).isNotNull();
            assertThat(inteiro(erro)).doesNotContain(CREDENCIAL.value(), "4d1c", chave);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 127, 255})
    void deve_recusar_versao_desconhecida(int versao) {
        // prova: formato que não conhecemos não é adivinhado · mata: byte da versão ignorado na leitura
        byte[] dados = cofre.encrypt(CONEXAO, CREDENCIAL).data().clone();
        dados[0] = (byte) versao;

        assertThatThrownBy(() -> cofre.decrypt(CONEXAO, new EncryptedCredential("k1", dados)))
                .isInstanceOf(UnreadableCredentialException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "k9"})
    void deve_recusar_o_cifrado_de_um_kid_que_nao_conhece(String kid) {
        // prova: chave retirada cedo não cai na ativa · mata: kid desconhecido lido com a ativa; NullPointerException
        byte[] dados = cofre.encrypt(CONEXAO, CREDENCIAL).data();

        assertThatThrownBy(() -> cofre.decrypt(CONEXAO, new EncryptedCredential(kid, dados)))
                .isInstanceOf(UnreadableCredentialException.class);
    }

    @Test
    void deve_ler_a_chave_anterior_e_gravar_com_a_ativa_durante_a_rotacao() {
        // prova: rotação sem janela de falha · mata: gravar com a primeira ou a última da lista; ler só com a ativa
        String nova = ChavesDeCifra.nova();
        CredentialCipher rodando = new AesGcmCredentialCipher("k1:" + chave + ",k2:" + nova, "k2");
        EncryptedCredential antigo = cofre.encrypt(CONEXAO, CREDENCIAL);
        EncryptedCredential novo = rodando.encrypt(CONEXAO, CREDENCIAL);

        assertThat(rodando.decrypt(CONEXAO, antigo).value()).isEqualTo(CREDENCIAL.value());
        assertThat(novo.kid()).isEqualTo("k2");
        assertThat(new AesGcmCredentialCipher("k2:" + nova, "k2").decrypt(CONEXAO, novo).value())
                .isEqualTo(CREDENCIAL.value());
        // a ordem da lista não escolhe: quem diz é o id ativo
        assertThat(new AesGcmCredentialCipher("k2:" + nova + ",k1:" + chave, "k1").encrypt(CONEXAO, CREDENCIAL).kid())
                .isEqualTo("k1");
    }

    private static Throwable recusa(String chaves, String ativa) {
        Throwable erro = catchThrowable(() -> new AesGcmCredentialCipher(chaves, ativa));
        assertThat(erro).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FINTRACK_CRYPTO_")
                // a causa do decodificador cita um caractere do valor
                .hasNoCause();
        return erro;
    }

    private static String inteiro(Throwable erro) {
        StringWriter texto = new StringWriter();
        erro.printStackTrace(new PrintWriter(texto));
        return texto.toString();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 16, 24, 31, 33, 64})
    void deve_recusar_chave_que_nao_tenha_32_bytes(int tamanho) {
        // prova: só AES-256 · mata: aceitar o que o JDK aceita (16 e 24); completar ou cortar a chave
        String curta = ChavesDeCifra.base64(ChavesDeCifra.bytes(tamanho));

        recusa("k1:" + curta, "k1");
        recusa("k1:" + chave + ",k2:" + curta, "k1");
    }

    @Test
    void deve_recusar_configuracao_ausente_ou_malformada_dizendo_so_o_nome_da_variavel() {
        // prova: a partida cai antes da primeira conexão, sem a chave no log · mata: entrada ignorada em silêncio;
        // mensagem ou causa com o valor
        String outra = ChavesDeCifra.nova();
        for (String chaves : new String[] {null, "", "  ", chave, "k1:", ":" + chave, "k1:" + chave + ",",
                "k1:" + chave + ",k2", "k1:" + chave.substring(1) + "!", "k1;" + chave, "k 1:" + chave,
                "k1:" + chave + ",k2:" + outra + ":x"}) {
            assertThat(inteiro(recusa(chaves, "k1"))).doesNotContain(chave.substring(1, 30), outra.substring(0, 30));
        }
        for (String ativa : new String[] {null, "", "k2", "K1"}) {
            assertThat(inteiro(recusa("k1:" + chave, ativa))).doesNotContain(chave.substring(0, 30));
        }
    }

    @Test
    void deve_recusar_kid_repetido_e_a_mesma_chave_com_dois_nomes() {
        // prova: rotação que não trocou nada, ou que sobrescreveu a anterior, não passa · mata: `Map.put` calado; só o
        // kid é conferido
        recusa("k1:" + chave + ",k1:" + ChavesDeCifra.nova(), "k1");
        recusa("k1:" + chave + ",k1:" + chave, "k1");
        recusa("k1:" + chave + ",k2:" + chave, "k2");
    }

    @Test
    void nao_deve_deixar_o_texto_claro_nem_a_chave_em_log_excecao_ou_tostring(CapturedOutput saida) {
        // prova: nada do segredo sai pelo caminho feliz nem pelo de erro · mata: log de depuração com o texto ou a
        // chave; mensagem de erro com o claro; cofre como record
        EncryptedCredential fechado = cofre.encrypt(CONEXAO, CREDENCIAL);
        cofre.decrypt(CONEXAO, fechado);
        Throwable erro = catchThrowable(() -> cofre.decrypt(OUTRA, fechado));

        assertThat(inteiro(erro) + cofre + fechado + saida.getAll())
                .doesNotContain(CREDENCIAL.value(), "4d1c", chave);
    }
}
