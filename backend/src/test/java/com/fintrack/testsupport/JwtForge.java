package com.fintrack.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Forja tokens JWT válidos e adulterados para a matriz de segurança (ADR-0002 4.2). Só JDK: a chave e o token
 * nascem em memória no teste, nunca de literal. ES256 usa o formato R||S do JWS (P1363), não o DER do JDK.
 */
public final class JwtForge {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private JwtForge() {
    }

    public static KeyPair novoParEs256() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Claims mínimas do ADR-0001: sub, roles, jti, iat, exp. */
    public static Map<String, Object> claims(String sub, String jti, Instant iat, Instant exp) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("sub", sub);
        c.put("roles", List.of("USER"));
        c.put("jti", jti);
        c.put("iat", iat.getEpochSecond());
        c.put("exp", exp.getEpochSecond());
        return c;
    }

    public static String assinadoEs256(KeyPair par, String kid, Map<String, Object> claims) {
        String assinavel = parte(cabecalho("ES256", kid)) + "." + parte(claims);
        return assinavel + "." + B64.encodeToString(assinarEs256(par, assinavel));
    }

    /** Assina de verdade (SHA-256 com ECDSA) um token com o cabeçalho que o teste quiser: kid, typ, jwk, jku, x5c. */
    public static String assinadoEs256ComCabecalho(KeyPair par, Map<String, Object> cabecalho,
            Map<String, Object> claims) {
        String assinavel = parte(cabecalho) + "." + parte(claims);
        return assinavel + "." + B64.encodeToString(assinarEs256(par, assinavel));
    }

    /** A assinatura certa, da chave certa, mas em DER (o formato do JDK) no lugar do R||S do JWS. */
    public static String comAssinaturaEmDer(KeyPair par, String kid, Map<String, Object> claims) {
        String assinavel = parte(cabecalho("ES256", kid)) + "." + parte(claims);
        try {
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(par.getPrivate());
            s.update(assinavel.getBytes(StandardCharsets.US_ASCII));
            return assinavel + "." + B64.encodeToString(s.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** R = S = 0 em 64 bytes (a assinatura «psíquica» do CVE-2022-21449). */
    public static String comAssinaturaZerada(String jwt) {
        String[] p = jwt.split("\\.", -1);
        return p[0] + "." + p[1] + "." + B64.encodeToString(new byte[64]);
    }

    /** Troca o corpo e mantém o cabeçalho e a assinatura do token original. */
    public static String comCorpoTrocado(String jwt, Map<String, Object> claims) {
        String[] p = jwt.split("\\.", -1);
        return p[0] + "." + parte(claims) + "." + p[2];
    }

    /** Ataque alg=none: cabeçalho sem algoritmo e assinatura vazia. */
    public static String algNone(Map<String, Object> claims) {
        return parte(cabecalho("none", null)) + "." + parte(claims) + ".";
    }

    /** Ataque de confusão de algoritmo: HS256 usando a chave PÚBLICA (codificada) como segredo do HMAC. */
    public static String hs256ComChavePublica(KeyPair par, String kid, Map<String, Object> claims) {
        String assinavel = parte(cabecalho("HS256", kid)) + "." + parte(claims);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(par.getPublic().getEncoded(), "HmacSHA256"));
            return assinavel + "." + B64.encodeToString(mac.doFinal(assinavel.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Troca exatamente um bit do primeiro byte da assinatura. */
    public static String comAssinaturaAdulterada(String jwt) {
        String[] p = jwt.split("\\.", -1);
        byte[] assinatura = Base64.getUrlDecoder().decode(p[2]);
        assinatura[0] ^= 0x01;
        return p[0] + "." + p[1] + "." + B64.encodeToString(assinatura);
    }

    public static boolean verificaEs256(KeyPair par, String jwt) {
        String[] p = jwt.split("\\.", -1);
        try {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initVerify(par.getPublic());
            s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
            return s.verify(Base64.getUrlDecoder().decode(p[2]));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    private static Map<String, Object> cabecalho(String alg, String kid) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("alg", alg);
        h.put("typ", "JWT");
        if (kid != null) {
            h.put("kid", kid);
        }
        return h;
    }

    private static byte[] assinarEs256(KeyPair par, String assinavel) {
        try {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initSign(par.getPrivate());
            s.update(assinavel.getBytes(StandardCharsets.US_ASCII));
            return s.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String parte(Map<String, Object> json) {
        return B64.encodeToString(escrever(json).getBytes(StandardCharsets.UTF_8));
    }

    private static String escrever(Object valor) {
        if (valor instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            boolean primeiro = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                sb.append(primeiro ? "" : ",").append(escrever(String.valueOf(e.getKey()))).append(':')
                        .append(escrever(e.getValue()));
                primeiro = false;
            }
            return sb.append('}').toString();
        }
        if (valor instanceof List<?> l) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < l.size(); i++) {
                sb.append(i == 0 ? "" : ",").append(escrever(l.get(i)));
            }
            return sb.append(']').toString();
        }
        if (valor instanceof Number || valor instanceof Boolean) {
            return String.valueOf(valor);
        }
        if (valor == null) {
            return "null";
        }
        String s = String.valueOf(valor);
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
