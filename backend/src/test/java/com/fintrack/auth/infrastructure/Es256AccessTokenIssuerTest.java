package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.JwtForge;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** M-0007, a assinatura ES256 do access token, conferida com a chave pública pelo JDK (não pela biblioteca que assina). */
@Tag("seguranca")
class Es256AccessTokenIssuerTest {

    private static final UUID SUB = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID JTI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-ffffffffffff");
    private static final Instant EMITIDO = Instant.parse("2026-01-15T12:00:00.987Z");

    private final KeyPair par = JwtForge.novoParEs256();

    private String emitir() {
        return new Es256AccessTokenIssuer(ChaveJwtDeTeste.emBase64(par), "test-kid-7")
                .issue(SUB, List.of("USER", "ADMIN"), JTI, EMITIDO, EMITIDO.plusSeconds(900));
    }

    @Test
    void deve_assinar_em_es256_com_o_kid_configurado_quando_emite() {
        // prova: alg e kid, assinatura R||S válida · mata: outro algoritmo; sem kid; chave efêmera no lugar da configurada
        String jwt = emitir();

        assertThat(JwtForge.verificaEs256(par, jwt)).isTrue();
        assertThat(JwtForge.verificaEs256(JwtForge.novoParEs256(), jwt)).isFalse();
        assertThat(ChaveJwtDeTeste.cabecalho(jwt).get("alg")).isEqualTo("ES256");
        assertThat(ChaveJwtDeTeste.cabecalho(jwt).get("kid")).isEqualTo("test-kid-7");
        assertThat(Base64.getUrlDecoder().decode(jwt.split("\\.")[2])).hasSize(64);
    }

    @Test
    void deve_levar_exatamente_sub_roles_jti_iat_e_exp_quando_emite() {
        // prova: as claims do ADR-0001 e nada além (nenhum dado pessoal) · mata: claim a mais ou a menos; exp em ms
        Map<?, ?> claims = ChaveJwtDeTeste.claims(emitir());

        assertThat(claims.keySet().stream().map(String::valueOf))
                .containsExactlyInAnyOrder("sub", "roles", "jti", "iat", "exp");
        assertThat(claims.get("sub")).isEqualTo(SUB.toString());
        assertThat(claims.get("jti")).isEqualTo(JTI.toString());
        assertThat(claims.get("roles")).isEqualTo(List.of("USER", "ADMIN"));
        assertThat(((Number) claims.get("iat")).longValue()).isEqualTo(EMITIDO.getEpochSecond());
        assertThat(((Number) claims.get("exp")).longValue()).isEqualTo(EMITIDO.getEpochSecond() + 900);
    }

    /** O texto dentro do base64 ou, quando não é base64, o próprio valor. */
    private static String decodificada(String chave) {
        try {
            return new String(Base64.getDecoder().decode(chave), StandardCharsets.ISO_8859_1).strip();
        } catch (IllegalArgumentException naoEBase64) {
            return chave;
        }
    }

    private static String chaveDeOutroTipo(String algoritmo, String curva) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance(algoritmo);
        if (curva == null) {
            g.initialize(2048);
        } else {
            g.initialize(new ECGenParameterSpec(curva));
        }
        return ChaveJwtDeTeste.emBase64(g.generateKeyPair());
    }

    @Test
    void deve_assinar_quando_a_chave_vem_no_formato_do_openssl_com_a_publica_embutida() {
        // prova: o que o `task up` grava no .env é aceito (o JDK não embute a pública; o openssl embute) · mata: exigir o
        // DER do tamanho que o JDK gera; montar a chave a partir de posição fixa no DER
        String chave = ChaveJwtDeTeste.emBase64ComPublicaEmbutida(par);
        assertThat(chave).as("não é a mesma codificação do JDK").isNotEqualTo(ChaveJwtDeTeste.emBase64(par));

        String jwt = new Es256AccessTokenIssuer(chave, "test-kid-7")
                .issue(SUB, List.of("USER"), JTI, EMITIDO, EMITIDO.plusSeconds(900));

        assertThat(JwtForge.verificaEs256(par, jwt)).isTrue();
    }

    static Stream<Arguments> configuracoesRecusadas() throws Exception {
        String boa = ChaveJwtDeTeste.emBase64(JwtForge.novoParEs256());
        return Stream.of(
                Arguments.of("chave nula", null, "test-kid"),
                Arguments.of("chave vazia", "", "test-kid"),
                Arguments.of("não é base64", "test-isto-nao-e-base64!", "test-kid"),
                Arguments.of("base64 de outra coisa", Base64.getEncoder().encodeToString("test".getBytes()), "test-kid"),
                Arguments.of("texto longo que não é PEM", Base64.getEncoder()
                        .encodeToString("test-isto-e-um-texto-qualquer-sem-cabecalho-nenhum".getBytes()), "test-kid"),
                Arguments.of("DER sem o PEM em volta", Base64.getEncoder()
                        .encodeToString(JwtForge.novoParEs256().getPrivate().getEncoded()), "test-kid"),
                Arguments.of("RSA", chaveDeOutroTipo("RSA", null), "test-kid"),
                Arguments.of("curva P-384", chaveDeOutroTipo("EC", "secp384r1"), "test-kid"),
                Arguments.of("kid nulo", boa, null),
                Arguments.of("kid em branco", boa, "  "));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("configuracoesRecusadas")
    void deve_recusar_a_configuracao_na_construcao_quando_a_chave_ou_o_kid_nao_servem(String caso, String chave,
            String kid) {
        // prova: falha na partida, não no primeiro login, e sem ecoar a chave, nem na causa (o log da partida imprime as
        // causas) · mata: aceitar e falhar ao assinar; concatenar a chave, em base64 ou decodificada, na mensagem
        assertThatThrownBy(() -> new Es256AccessTokenIssuer(chave, kid)).isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> {
                    for (Throwable t = e; t != null && chave != null && !chave.isEmpty(); t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain(chave)
                                .doesNotContain(decodificada(chave));
                    }
                });
    }
}
