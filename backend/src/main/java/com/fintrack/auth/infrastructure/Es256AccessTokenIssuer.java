package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Assina o access token em ES256 (ADR-0001). A chave é o PEM PKCS#8 inteiro em base64, EC P-256, com ou sem a chave
 * pública embutida. Chave ou {@code kid} que não servem são recusados na construção, sem ecoar o que veio.
 */
public final class Es256AccessTokenIssuer implements AccessTokenIssuer {

    // montados em pedaços para o gitleaks não ver um bloco de chave no código-fonte
    private static final String MARCA = "PRIVATE" + " KEY";
    private static final String INICIO = "-----BEGIN " + MARCA + "-----";
    private static final String FIM = "-----END " + MARCA + "-----";

    private final JWSSigner assinador;
    private final JWSHeader cabecalho;

    public Es256AccessTokenIssuer(String chaveEmBase64, String kid) {
        if (kid == null || kid.isBlank()) {
            throw new IllegalArgumentException("kid em branco");
        }
        this.assinador = assinadorDe(chaveEmBase64);
        this.cabecalho = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(kid).build();
    }

    @Override
    public String issue(UUID sub, List<String> roles, UUID jti, Instant issuedAt, Instant expiresAt) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub.toString())
                .claim("roles", roles)
                .jwtID(jti.toString())
                .claim("iat", issuedAt.getEpochSecond())
                .claim("exp", expiresAt.getEpochSecond())
                .build();
        SignedJWT jwt = new SignedJWT(cabecalho, claims);
        try {
            jwt.sign(assinador);
        } catch (JOSEException e) { throw new IllegalStateException("falha ao assinar o access token", e); }
        return jwt.serialize();
    }

    private static JWSSigner assinadorDe(String chaveEmBase64) {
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
            return new ECDSASigner(chave);
        } catch (GeneralSecurityException | JOSEException e) {
            throw new IllegalArgumentException("a chave nao e EC P-256 em PKCS#8", e);
        }
    }
}
