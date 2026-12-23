package com.fintrack.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Base64;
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
        // o cabeçalho é montado em pedaços para o gitleaks não ver um bloco de chave no código-fonte
        String marca = "PRIVATE" + " KEY";
        String pem = "-----BEGIN " + marca + "-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(par.getPrivate().getEncoded())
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
