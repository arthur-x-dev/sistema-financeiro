package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Assina o access token em ES256 (ADR-0001), com a chave de {@link ChaveEs256}. Chave ou {@code kid} que não servem são
 * recusados na construção, sem ecoar o que veio.
 */
public final class Es256AccessTokenIssuer implements AccessTokenIssuer {

    private final JWSSigner assinador;
    private final JWSHeader cabecalho;

    public Es256AccessTokenIssuer(String chaveEmBase64, String kid) {
        if (kid == null || kid.isBlank()) {
            throw new IllegalArgumentException("kid em branco");
        }
        try {
            this.assinador = new ECDSASigner(ChaveEs256.privada(chaveEmBase64));
        } catch (JOSEException e) { throw new IllegalArgumentException("a chave nao serve para ES256", e); }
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
}
