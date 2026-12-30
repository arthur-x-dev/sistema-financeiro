package com.fintrack.integrations.infrastructure.crypto;

import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.integrations.domain.port.UnreadableCredentialException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM (ADR-0001, seção 5). Gravado: {@code 0x01 || nonce(12) || cifrado+etiqueta(16)}. Dado autenticado:
 * {@code 0x01 || kid em UTF-8 || 0x00 || os 16 bytes do id da conexão}. Lê com qualquer chave conhecida e grava com a
 * ativa.
 */
public final class AesGcmCredentialCipher implements CredentialCipher {

    private static final String CHAVES = "FINTRACK_CRYPTO_KEYS";
    private static final String ATIVA = "FINTRACK_CRYPTO_ACTIVE_KEY_ID";
    private static final Pattern KID = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final byte VERSAO = 1;
    private static final int BYTES_DA_CHAVE = 32;
    private static final int BYTES_DO_NONCE = 12;
    private static final int BYTES_DA_ETIQUETA = 16;
    private static final int CABECALHO = 1 + BYTES_DO_NONCE;

    private final Map<String, SecretKey> chaves;
    private final String ativa;
    private final SecureRandom sorteio = new SecureRandom();

    /**
     * Lê as chaves de {@code kid:base64,kid:base64}. As mensagens de recusa dizem a variável e nunca o valor.
     *
     * @throws IllegalArgumentException quando a configuração não vale
     */
    public AesGcmCredentialCipher(String keys, String activeKid) {
        this.chaves = ler(keys);
        if (activeKid == null || !chaves.containsKey(activeKid)) {
            throw new IllegalArgumentException(ATIVA + " ausente ou sem chave correspondente em " + CHAVES);
        }
        this.ativa = activeKid;
    }

    @Override
    public EncryptedCredential encrypt(UUID connectionId, ConnectionCredential credential) {
        byte[] nonce = new byte[BYTES_DO_NONCE];
        sorteio.nextBytes(nonce);
        try {
            byte[] cifrado = gcm(Cipher.ENCRYPT_MODE, ativa, chaves.get(ativa), nonce, connectionId)
                    .doFinal(credential.value().getBytes(StandardCharsets.UTF_8));
            byte[] dados = ByteBuffer.allocate(CABECALHO + cifrado.length)
                    .put(VERSAO).put(nonce).put(cifrado).array();
            return new EncryptedCredential(ativa, dados);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("falha ao cifrar a credencial", e);
        }
    }

    @Override
    public ConnectionCredential decrypt(UUID connectionId, EncryptedCredential encrypted) {
        SecretKey chave = chaves.get(encrypted.kid());
        byte[] dados = encrypted.data();
        if (chave == null || dados == null || dados.length < CABECALHO + BYTES_DA_ETIQUETA || dados[0] != VERSAO) {
            throw new UnreadableCredentialException();
        }
        try {
            byte[] claro = gcm(Cipher.DECRYPT_MODE, encrypted.kid(), chave, Arrays.copyOfRange(dados, 1, CABECALHO),
                    connectionId).doFinal(dados, CABECALHO, dados.length - CABECALHO);
            return new ConnectionCredential(new String(claro, StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            // sem a causa: quem tenta abrir não fica sabendo qual conferência falhou
            throw new UnreadableCredentialException();
        }
    }

    /** Um {@code Cipher} por operação: a instância guarda estado e não é segura entre threads. */
    private static Cipher gcm(int modo, String kid, SecretKey chave, byte[] nonce, UUID conexao)
            throws GeneralSecurityException {
        Cipher cifra = Cipher.getInstance("AES/GCM/NoPadding");
        cifra.init(modo, chave, new GCMParameterSpec(BYTES_DA_ETIQUETA * Byte.SIZE, nonce));
        byte[] nome = kid.getBytes(StandardCharsets.UTF_8);
        cifra.updateAAD(ByteBuffer.allocate(1 + nome.length + 1 + 2 * Long.BYTES)
                .put(VERSAO).put(nome).put((byte) 0)
                .putLong(conexao.getMostSignificantBits()).putLong(conexao.getLeastSignificantBits())
                .array());
        return cifra;
    }

    private static Map<String, SecretKey> ler(String texto) {
        if (texto == null || texto.isBlank()) {
            throw new IllegalArgumentException(CHAVES + " ausente");
        }
        Map<String, SecretKey> lidas = new HashMap<>();
        // limite -1: a vírgula ou os dois-pontos sobrando viram entrada vazia, que é recusada
        for (String entrada : texto.split(",", -1)) {
            String[] partes = entrada.split(":", -1);
            if (partes.length != 2 || !KID.matcher(partes[0]).matches()) {
                throw new IllegalArgumentException(CHAVES + " malformada: use kid:base64 separados por virgula");
            }
            SecretKey chave = new SecretKeySpec(decodificar(partes[1]), "AES");
            if (lidas.containsValue(chave)) {
                throw new IllegalArgumentException(CHAVES + " repete a mesma chave");
            }
            if (lidas.put(partes[0], chave) != null) {
                throw new IllegalArgumentException(CHAVES + " repete um kid");
            }
        }
        return lidas;
    }

    private static byte[] decodificar(String base64) {
        byte[] material;
        try {
            material = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            // sem a causa: a mensagem do decodificador cita um caractere do valor
            throw new IllegalArgumentException(CHAVES + " com chave fora de base64");
        }
        if (material.length != BYTES_DA_CHAVE) {
            throw new IllegalArgumentException(CHAVES + " exige chaves de 32 bytes");
        }
        return material;
    }
}
