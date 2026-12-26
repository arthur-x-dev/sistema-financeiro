package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.AccessTokenVerifier;
import com.fintrack.auth.application.port.out.VerifiedAccessToken;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Confere o access token que o {@link Es256AccessTokenIssuer} assina. Algoritmo, chave e {@code kid} são os configurados:
 * o cabeçalho do token só pode concordar com eles, nunca escolher. As claims só são lidas depois de a assinatura conferir.
 */
public final class Es256AccessTokenVerifier implements AccessTokenVerifier {

    private static final int TAMANHO_MAXIMO = 4096;

    /** O parser do Nimbus pula caracteres que não são de base64url; aqui eles recusam o token. */
    private static final Pattern TRES_PARTES = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

    /** Relógios tortos entre instâncias, só para o começo da validade: no fim, esticaria a sessão. */
    private static final Duration TOLERANCIA_NO_COMECO = Duration.ofSeconds(30);

    private final JWSVerifier assinatura;
    private final String kid;
    private final Clock clock;

    public Es256AccessTokenVerifier(String chaveEmBase64, String kid, Clock clock) {
        try {
            this.assinatura = new ECDSAVerifier(ChaveEs256.publicaDe(ChaveEs256.privada(chaveEmBase64)));
        } catch (JOSEException e) { throw new IllegalArgumentException("a chave nao serve para ES256", e); }
        this.kid = kid;
        this.clock = clock;
    }

    @Override
    public Optional<VerifiedAccessToken> verify(String token) {
        if (token.length() > TAMANHO_MAXIMO || !TRES_PARTES.matcher(token).matches()) {
            return Optional.empty();
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!cabecalhoServe(jwt.getHeader()) || !jwt.verify(assinatura)) {
                return Optional.empty();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            return noPrazo(claims)
                    ? Optional.of(new VerifiedAccessToken(uuid(claims.getSubject()), uuid(claims.getJWTID()),
                            claims.getExpirationTime().toInstant()))
                    : Optional.empty();
        } catch (ParseException | JOSEException | RuntimeException e) {
            // RuntimeException inteira: o texto vem de qualquer um, e o parser lança mais do que declara (o cabeçalho
            // JSON null dá NullPointerException); aqui não há banco nem rede cuja falha se esconderia
            return Optional.empty();
        }
    }

    private boolean cabecalhoServe(JWSHeader cabecalho) {
        return JWSAlgorithm.ES256.equals(cabecalho.getAlgorithm()) && kid.equals(cabecalho.getKeyID())
                && (cabecalho.getType() == null || JOSEObjectType.JWT.equals(cabecalho.getType()));
    }

    private boolean noPrazo(JWTClaimsSet claims) {
        Date emitidoEm = claims.getIssueTime();
        Date expiraEm = claims.getExpirationTime();
        Date valeDesde = claims.getNotBeforeTime();
        if (emitidoEm == null || expiraEm == null) {
            return false;
        }
        Instant agora = clock.instant();
        Instant comeco = agora.plus(TOLERANCIA_NO_COMECO);
        return agora.isBefore(expiraEm.toInstant()) && !emitidoEm.toInstant().isAfter(comeco)
                && (valeDesde == null || !valeDesde.toInstant().isAfter(comeco));
    }

    /** {@code UUID.fromString} aceita grafias abreviadas; só vale a que volta igual. */
    private static UUID uuid(String texto) {
        if (texto == null) {
            throw new IllegalArgumentException("claim ausente");
        }
        UUID uuid = UUID.fromString(texto);
        if (!uuid.toString().equalsIgnoreCase(texto)) {
            throw new IllegalArgumentException("UUID abreviado");
        }
        return uuid;
    }
}
