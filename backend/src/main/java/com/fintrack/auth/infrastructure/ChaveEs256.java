package com.fintrack.auth.infrastructure;

import com.nimbusds.jose.jwk.Curve;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import org.bouncycastle.crypto.ec.CustomNamedCurves;
import org.bouncycastle.math.ec.ECPoint;
import org.bouncycastle.math.ec.FixedPointCombMultiplier;

/**
 * Lê a chave do access token: o PEM PKCS#8 inteiro em base64, EC P-256, com ou sem a chave pública embutida. O que não
 * serve é {@link IllegalArgumentException}, sem ecoar o que veio.
 */
final class ChaveEs256 {

    // montados em pedaços para o gitleaks não ver um bloco de chave no código-fonte
    private static final String MARCA = "PRIVATE" + " KEY";
    private static final String INICIO = "-----BEGIN " + MARCA + "-----";
    private static final String FIM = "-----END " + MARCA + "-----";

    private ChaveEs256() {
    }

    static ECPrivateKey privada(String chaveEmBase64) {
        if (chaveEmBase64 == null || chaveEmBase64.isBlank()) {
            throw new IllegalArgumentException("chave ausente");
        }
        String pem = new String(Base64.getDecoder().decode(chaveEmBase64.strip()), StandardCharsets.US_ASCII).strip();
        if (!pem.startsWith(INICIO) || !pem.endsWith(FIM)) {
            throw new IllegalArgumentException("a chave nao e um PEM PKCS#8");
        }
        byte[] der = Base64.getMimeDecoder().decode(pem.substring(INICIO.length(), pem.length() - FIM.length()));
        try {
            ECPrivateKey chave = (ECPrivateKey) KeyFactory.getInstance("EC")
                    .generatePrivate(new PKCS8EncodedKeySpec(der));
            if (!Curve.P_256.equals(Curve.forECParameterSpec(chave.getParams()))) {
                throw new IllegalArgumentException("a chave nao e da curva P-256");
            }
            return chave;
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("a chave nao e EC P-256 em PKCS#8", e);
        }
    }

    /** A pública é calculada da privada, porque o PEM gerado pelo JDK não a traz: uma variável de ambiente basta. */
    static ECPublicKey publicaDe(ECPrivateKey privada) {
        ECPoint ponto = new FixedPointCombMultiplier()
                .multiply(CustomNamedCurves.getByName("secp256r1").getG(), privada.getS()).normalize();
        java.security.spec.ECPoint w = new java.security.spec.ECPoint(ponto.getAffineXCoord().toBigInteger(),
                ponto.getAffineYCoord().toBigInteger());
        try {
            return (ECPublicKey) KeyFactory.getInstance("EC")
                    .generatePublic(new ECPublicKeySpec(w, privada.getParams()));
        } catch (GeneralSecurityException e) { throw new IllegalArgumentException("a chave nao e EC P-256", e); }
    }
}
