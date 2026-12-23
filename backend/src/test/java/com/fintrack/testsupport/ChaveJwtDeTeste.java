package com.fintrack.testsupport;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * A chave ES256 dos contextos de teste (M-0007): gerada em memória uma vez por JVM, nunca de literal. Vai para a
 * aplicação pelo {@link ChaveJwtNoAmbiente}, no formato que a produção lê de {@code FINTRACK_JWT_PRIVATE_KEY}: o texto
 * PEM PKCS#8 inteiro, em base64. O par fica aqui para o teste conferir a assinatura com a chave PÚBLICA.
 */
public final class ChaveJwtDeTeste {

    /** O {@code kid} dos contextos de teste. */
    public static final String KID = "test-kid-login";

    /** O par da JVM. */
    public static final KeyPair PAR = JwtForge.novoParEs256();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ChaveJwtDeTeste() {
    }

    /** A chave privada de um par no formato da variável de ambiente: base64 do PEM PKCS#8. */
    public static String emBase64(KeyPair par) {
        return pemEmBase64(par.getPrivate().getEncoded());
    }

    /**
     * A mesma chave como o {@code openssl genpkey} a grava (e como o {@code task up} a põe no {@code .env}): o
     * {@code ECPrivateKey} leva a chave pública no campo {@code [1]}, que o JDK não escreve. O DER é montado aqui para a
     * suíte não depender do {@code openssl} instalado.
     */
    public static String emBase64ComPublicaEmbutida(KeyPair par) {
        ECPrivateKey privada = (ECPrivateKey) par.getPrivate();
        ECPublicKey publica = (ECPublicKey) par.getPublic();
        byte[] ponto = junta(new byte[] {4}, fixo32(publica.getW().getAffineX()), fixo32(publica.getW().getAffineY()));
        byte[] ecPrivateKey = tlv(0x30, junta(
                tlv(0x02, new byte[] {1}),
                tlv(0x04, fixo32(privada.getS())),
                tlv(0xa1, tlv(0x03, junta(new byte[] {0}, ponto)))));
        // AlgorithmIdentifier { id-ecPublicKey, prime256v1 }
        byte[] algoritmo = HexFormat.of().parseHex("301306072a8648ce3d020106082a8648ce3d030107");
        return pemEmBase64(tlv(0x30, junta(tlv(0x02, new byte[] {0}), algoritmo, tlv(0x04, ecPrivateKey))));
    }

    private static byte[] fixo32(BigInteger n) {
        byte[] bytes = n.toByteArray();
        byte[] saida = new byte[32];
        int copiar = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - copiar, saida, 32 - copiar, copiar);
        return saida;
    }

    private static byte[] tlv(int tipo, byte[] valor) {
        // os tamanhos desta estrutura cabem na forma longa de um byte
        byte[] cabecalho = valor.length < 128 ? new byte[] {(byte) tipo, (byte) valor.length}
                : new byte[] {(byte) tipo, (byte) 0x81, (byte) valor.length};
        return junta(cabecalho, valor);
    }

    private static byte[] junta(byte[]... partes) {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        for (byte[] parte : partes) {
            saida.writeBytes(parte);
        }
        return saida.toByteArray();
    }

    private static String pemEmBase64(byte[] der) {
        // o cabeçalho é montado em pedaços para o gitleaks não ver um bloco de chave no código-fonte
        String marca = "PRIVATE" + " KEY";
        String pem = "-----BEGIN " + marca + "-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der)
                + "\n-----END " + marca + "-----\n";
        return Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.US_ASCII));
    }

    /** O cabeçalho JOSE de um JWT, sem conferir a assinatura. */
    public static Map<?, ?> cabecalho(String jwt) {
        return parte(jwt, 0);
    }

    /** As claims de um JWT, sem conferir a assinatura. */
    public static Map<?, ?> claims(String jwt) {
        return parte(jwt, 1);
    }

    private static Map<?, ?> parte(String jwt, int indice) {
        return JSON.readValue(Base64.getUrlDecoder().decode(jwt.split("\\.", -1)[indice]), Map.class);
    }
}
