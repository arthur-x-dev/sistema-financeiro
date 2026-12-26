package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.VerifiedAccessToken;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.JwtForge;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * M-0029, a validação do access token (ADR-0002 4.2, «JWT adulterado»). Todo token recusado aqui parte de um que passa,
 * com uma coisa só trocada. O relógio é fixo e no passado em relação à máquina: quem ler o do sistema recusa tudo.
 */
@Tag("seguranca")
class Es256AccessTokenVerifierTest {

    private static final UUID SUB = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID JTI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-ffffffffffff");
    private static final Instant AGORA = Instant.parse("2026-01-15T12:00:00Z");
    private static final String KID = "test-kid-7";
    private static final KeyPair PAR = JwtForge.novoParEs256();
    private static final KeyPair INTRUSO = JwtForge.novoParEs256();

    private final Es256AccessTokenVerifier verificador = verificador(ChaveJwtDeTeste.emBase64(PAR));

    private static Es256AccessTokenVerifier verificador(String chave) {
        return new Es256AccessTokenVerifier(chave, KID, Clock.fixed(AGORA, ZoneOffset.UTC));
    }

    private static Map<String, Object> claims() {
        return JwtForge.claims(SUB.toString(), JTI.toString(), AGORA.minusSeconds(60), AGORA.plusSeconds(840));
    }

    private static Map<String, Object> claimsCom(String nome, Object valor) {
        Map<String, Object> c = claims();
        c.put(nome, valor);
        return c;
    }

    private static Map<String, Object> claimsSem(String nome) {
        Map<String, Object> c = claims();
        c.remove(nome);
        return c;
    }

    private static Map<String, Object> cabecalho(String alg, String kid) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("alg", alg);
        if (kid != null) {
            h.put("kid", kid);
        }
        return h;
    }

    private static Map<String, Object> cabecalhoCom(String nome, Object valor) {
        Map<String, Object> h = cabecalho("ES256", KID);
        h.put(nome, valor);
        return h;
    }

    private static String assinado(Map<String, Object> claims) {
        return JwtForge.assinadoEs256(PAR, KID, claims);
    }

    private static String comCabecalho(Map<String, Object> cabecalho) {
        return JwtForge.assinadoEs256ComCabecalho(PAR, cabecalho, claims());
    }

    private static Map<String, Object> jwkDo(KeyPair par) {
        java.security.interfaces.ECPublicKey publica = (java.security.interfaces.ECPublicKey) par.getPublic();
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "EC");
        jwk.put("crv", "P-256");
        jwk.put("x", coordenada(publica.getW().getAffineX()));
        jwk.put("y", coordenada(publica.getW().getAffineY()));
        return jwk;
    }

    private static String coordenada(java.math.BigInteger n) {
        byte[] bytes = n.toByteArray();
        byte[] saida = new byte[32];
        int copiar = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - copiar, saida, 32 - copiar, copiar);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(saida);
    }

    private static String hmac(byte[] segredo, Map<String, Object> claims) throws Exception {
        String semAssinatura = JwtForge.assinadoEs256ComCabecalho(PAR, cabecalho("HS256", KID), claims);
        String assinavel = semAssinatura.substring(0, semAssinatura.lastIndexOf('.'));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(segredo, "HmacSHA256"));
        return assinavel + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(assinavel.getBytes(StandardCharsets.US_ASCII)));
    }

    // ---- o que vale ----------------------------------------------------------------------------------------

    @Test
    void deve_devolver_sub_e_jti_quando_o_token_e_o_que_a_emissao_assina() {
        // prova: emissão e validação combinam, com a mesma variável de ambiente nos dois formatos de chave
        // mata: exigir iss, aud ou typ que a emissão não põe; só aceitar a chave com a pública embutida (ou sem)
        for (String chave : List.of(ChaveJwtDeTeste.emBase64(PAR), ChaveJwtDeTeste.emBase64ComPublicaEmbutida(PAR))) {
            String jwt = new Es256AccessTokenIssuer(chave, KID)
                    .issue(SUB, List.of("USER"), JTI, AGORA, AGORA.plusSeconds(900));

            assertThat(verificador(chave).verify(jwt))
                    .contains(new VerifiedAccessToken(SUB, JTI, AGORA.plusSeconds(900)));
        }
    }

    static Stream<Arguments> aceitos() {
        return Stream.of(
                Arguments.of("typ JWT", comCabecalho(cabecalhoCom("typ", "JWT"))),
                Arguments.of("sem typ", comCabecalho(cabecalho("ES256", KID))),
                Arguments.of("sem roles (o papel vem do banco)", assinado(claimsSem("roles"))),
                Arguments.of("roles de outro tipo", assinado(claimsCom("roles", "ADMIN"))),
                Arguments.of("exp um segundo à frente", assinado(claimsCom("exp", AGORA.plusSeconds(1).getEpochSecond()))),
                Arguments.of("iat 30 s no futuro", assinado(claimsCom("iat", AGORA.plusSeconds(30).getEpochSecond()))),
                Arguments.of("nbf 30 s no futuro", assinado(claimsCom("nbf", AGORA.plusSeconds(30).getEpochSecond()))),
                Arguments.of("nbf no passado", assinado(claimsCom("nbf", AGORA.minusSeconds(5).getEpochSecond()))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("aceitos")
    void deve_aceitar_quando_a_diferenca_e_permitida(String caso, String jwt) {
        // prova: as fronteiras pelo lado de dentro · mata: tolerância menor que 30 s; exigir roles ou typ
        // M-0009: a validade sai junto, a do próprio token: é ela que diz até quando guardar a revogação
        Instant exp = caso.startsWith("exp um segundo") ? AGORA.plusSeconds(1) : AGORA.plusSeconds(840);
        assertThat(verificador.verify(jwt)).as(caso).contains(new VerifiedAccessToken(SUB, JTI, exp));
    }

    // ---- o que não vale ------------------------------------------------------------------------------------

    static Stream<Arguments> assinaturaEAlgoritmo() throws Exception {
        String valido = assinado(claims());
        byte[] publica = PAR.getPublic().getEncoded();
        String pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(publica)
                + "\n-----END PUBLIC KEY-----\n";
        return Stream.of(
                Arguments.of("alg none", JwtForge.algNone(claims())),
                Arguments.of("HS256 com a pública em DER", hmac(publica, claims())),
                Arguments.of("HS256 com a pública em base64",
                        hmac(Base64.getEncoder().encodeToString(publica).getBytes(StandardCharsets.US_ASCII), claims())),
                Arguments.of("HS256 com a pública em PEM", hmac(pem.getBytes(StandardCharsets.US_ASCII), claims())),
                Arguments.of("alg ES384 sobre assinatura boa", comCabecalho(cabecalho("ES384", KID))),
                Arguments.of("outra chave EC", JwtForge.assinadoEs256(INTRUSO, KID, claims())),
                Arguments.of("jwk do intruso no cabeçalho",
                        JwtForge.assinadoEs256ComCabecalho(INTRUSO, cabecalhoCom("jwk", jwkDo(INTRUSO)), claims())),
                Arguments.of("jku do intruso", JwtForge.assinadoEs256ComCabecalho(INTRUSO,
                        cabecalhoCom("jku", "https://intruso.exemplo.test/jwks.json"), claims())),
                Arguments.of("x5c do intruso", JwtForge.assinadoEs256ComCabecalho(INTRUSO,
                        cabecalhoCom("x5c", List.of(Base64.getEncoder()
                                .encodeToString(INTRUSO.getPublic().getEncoded()))), claims())),
                Arguments.of("assinatura em DER", JwtForge.comAssinaturaEmDer(PAR, KID, claims())),
                Arguments.of("assinatura zerada", JwtForge.comAssinaturaZerada(valido)),
                Arguments.of("assinatura vazia", valido.substring(0, valido.lastIndexOf('.') + 1)),
                Arguments.of("um bit da assinatura", JwtForge.comAssinaturaAdulterada(valido)),
                Arguments.of("sub trocado sem reassinar", JwtForge.comCorpoTrocado(valido,
                        claimsCom("sub", "0198a1b2-c3d4-7e5f-8a9b-000000000001"))),
                Arguments.of("kid desconhecido", JwtForge.assinadoEs256(PAR, "test-kid-8", claims())),
                Arguments.of("sem kid", comCabecalho(cabecalho("ES256", null))),
                Arguments.of("typ de outro tipo de token", comCabecalho(cabecalhoCom("typ", "refresh+jwt"))),
                Arguments.of("crit desconhecido", comCabecalho(cabecalhoCom("crit", List.of("test-ext")))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("assinaturaEAlgoritmo")
    void deve_recusar_quando_o_cabecalho_ou_a_assinatura_nao_sao_os_da_emissao(String caso, String jwt) {
        // prova: alg, kid e chave fixos · mata: escolher o algoritmo ou a chave pelo cabeçalho; kid ignorado;
        // assinatura não conferida
        assertThat(verificador.verify(jwt)).as(caso).isEmpty();
    }

    static Stream<Arguments> claimsRuins() {
        return Stream.of(
                Arguments.of("sem sub", claimsSem("sub")),
                Arguments.of("sem jti", claimsSem("jti")),
                Arguments.of("sem iat", claimsSem("iat")),
                Arguments.of("sem exp", claimsSem("exp")),
                Arguments.of("sub número", claimsCom("sub", 42)),
                Arguments.of("sub que não é UUID", claimsCom("sub", "test-usuario")),
                Arguments.of("sub UUID abreviado", claimsCom("sub", "1-1-1-1-1")),
                Arguments.of("jti número", claimsCom("jti", 42)),
                Arguments.of("jti que não é UUID", claimsCom("jti", "test-jti")),
                Arguments.of("iat texto", claimsCom("iat", "ontem")),
                Arguments.of("exp texto", claimsCom("exp", "amanhã")),
                Arguments.of("nbf texto", claimsCom("nbf", "nunca")),
                Arguments.of("exp igual a agora", claimsCom("exp", AGORA.getEpochSecond())),
                Arguments.of("exp há um segundo", claimsCom("exp", AGORA.minusSeconds(1).getEpochSecond())),
                Arguments.of("iat 31 s no futuro", claimsCom("iat", AGORA.plusSeconds(31).getEpochSecond())),
                Arguments.of("nbf 31 s no futuro", claimsCom("nbf", AGORA.plusSeconds(31).getEpochSecond())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("claimsRuins")
    void deve_recusar_quando_uma_claim_falta_tem_outro_tipo_ou_esta_fora_do_tempo(String caso,
            Map<String, Object> claims) {
        // prova: assinatura boa não basta · mata: claim opcional; tolerância no exp; iat ou nbf ignorados
        assertThat(verificador.verify(assinado(claims))).as(caso).isEmpty();
    }

    static Stream<Arguments> formatos() {
        String valido = assinado(claims());
        return Stream.of(
                Arguments.of("vazio", ""),
                Arguments.of("o refresh opaco", "dGVzdC1yZWZyZXNoLW9wYWNvLWRlLW1lbnRpcmEtMTIzNDU"),
                Arguments.of("uma parte", "test"),
                Arguments.of("duas partes", "test.test"),
                Arguments.of("quatro partes", valido + ".dGVzdA"),
                Arguments.of("cinco partes (JWE)", "eyJhbGciOiJkaXIiLCJlbmMiOiJBMjU2R0NNIn0..dGVzdA.dGVzdA.dGVzdA"),
                Arguments.of("ponto no fim", valido + "."),
                Arguments.of("não é base64", "@@@.@@@.@@@"),
                Arguments.of("corpo que não é JSON", "eyJhbGciOiJFUzI1NiJ9.dGVzdA.dGVzdA"),
                Arguments.of("espaço no meio", valido.replace(".", " .")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("formatos")
    void deve_recusar_sem_lancar_quando_o_texto_nao_e_um_jws_de_tres_partes(String caso, String jwt) {
        // prova: lixo vira recusa, nunca exceção (que seria 500) · mata: parse sem tratar o erro; aceitar JWE
        assertThat(verificador.verify(jwt)).as(caso).isEmpty();
    }

    static Stream<Arguments> cabecalhosQueNaoSaoObjeto() {
        return Stream.of("null", " null ", "[]", "1", "\"test\"", "true")
                .map(json -> Arguments.of("cabeçalho «" + json + "»", Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(json.getBytes(StandardCharsets.UTF_8)) + ".e30.AA"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cabecalhosQueNaoSaoObjeto")
    void deve_recusar_sem_lancar_quando_o_cabecalho_jose_nao_e_um_objeto_json(String caso, String jwt) {
        // prova: sem chave nenhuma não se chega a um 500 · mata: tratar só as exceções que o parser declara (o
        // cabeçalho «null» faz o Nimbus lançar NullPointerException)
        assertThat(verificador.verify(jwt)).as(caso).isEmpty();
    }

    static Stream<Arguments> assinaturaComCaractereDeFora() {
        String valido = assinado(claims());
        int meio = valido.lastIndexOf('.') + 5;
        return Stream.of(
                Arguments.of("= no fim", valido + "="),
                Arguments.of("~ no fim", valido + "~"),
                Arguments.of("~ no meio", valido.substring(0, meio) + "~" + valido.substring(meio)),
                Arguments.of("espaço no meio", valido.substring(0, meio) + " " + valido.substring(meio)),
                Arguments.of("quebra de linha no fim", valido + "\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("assinaturaComCaractereDeFora")
    void deve_recusar_quando_a_assinatura_boa_leva_um_caractere_que_nao_e_base64url(String caso, String jwt) {
        // prova: um token só tem uma grafia · mata: deixar a forma por conta do Nimbus, que pula o caractere e confere
        assertThat(verificador.verify(jwt)).as(caso).isEmpty();
    }

    /** Token bem assinado com exatamente {@code tamanho} caracteres, esticado no cabeçalho e nas claims. */
    private static String assinadoComTamanho(int tamanho) {
        // base64 sem preenchimento não tem todo comprimento: o enchimento do cabeçalho cobre os que faltam
        for (int noCabecalho = 0; noCabecalho < 3; noCabecalho++) {
            Map<String, Object> cabecalho = cabecalhoCom("test", "a".repeat(noCabecalho));
            for (int nasClaims = 2500; nasClaims < 3100; nasClaims++) {
                String jwt = JwtForge.assinadoEs256ComCabecalho(PAR, cabecalho,
                        claimsCom("test", "a".repeat(nasClaims)));
                if (jwt.length() == tamanho) {
                    return jwt;
                }
            }
        }
        throw new AssertionError("não há token de " + tamanho + " caracteres");
    }

    @Test
    void deve_aceitar_4096_caracteres_e_recusar_4097_quando_os_dois_sao_bem_assinados() {
        // prova: a fronteira do teto, dos dois lados · mata: >= no lugar de >; teto um a mais ou a menos
        String noTeto = assinadoComTamanho(4096);
        String acima = assinadoComTamanho(4097);

        assertThat(noTeto).hasSize(4096);
        assertThat(acima).hasSize(4097);
        assertThat(verificador.verify(noTeto))
                .contains(new VerifiedAccessToken(SUB, JTI, AGORA.plusSeconds(840)));
        assertThat(verificador.verify(acima)).isEmpty();
    }

    @Test
    void deve_recusar_quando_o_token_passa_de_4096_caracteres_mesmo_bem_assinado() {
        // prova: teto antes de decodificar · mata: sem teto
        String grande = assinado(claimsCom("test", "a".repeat(4096)));
        String pequeno = assinado(claimsCom("test", "a".repeat(2000)));

        assertThat(pequeno.length()).isLessThan(4096);
        assertThat(grande.length()).isGreaterThan(4096);
        assertThat(verificador.verify(pequeno)).isPresent();
        assertThat(verificador.verify(grande)).isEmpty();
    }
}
