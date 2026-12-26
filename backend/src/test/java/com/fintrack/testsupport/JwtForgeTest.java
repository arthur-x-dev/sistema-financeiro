package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

@Tag("seguranca")
class JwtForgeTest {

    private final KeyPair par = JwtForge.novoParEs256();
    private final Map<String, Object> claims = JwtForge.claims(
            "test-usuario", "test-jti", TestClock.INICIO, TestClock.INICIO.plusSeconds(600));

    @Test
    void deve_gerar_token_es256_verificavel_com_a_chave_publica_quando_assinado_com_a_privada() {
        // quando
        String jwt = JwtForge.assinadoEs256(par, "test-kid-1", claims);

        // então
        assertThat(JwtForge.verificaEs256(par, jwt)).isTrue();
        assertThat(JwtForge.verificaEs256(JwtForge.novoParEs256(), jwt)).isFalse();
        assertThat(cabecalho(jwt)).containsEntry("alg", "ES256").containsEntry("kid", "test-kid-1");
        assertThat(Base64.getUrlDecoder().decode(jwt.split("\\.")[2])).hasSize(64); // R||S, não DER
    }

    @Test
    void deve_levar_as_claims_do_adr_quando_usa_o_helper() {
        // quando
        String jwt = JwtForge.assinadoEs256(par, "test-kid-1", claims);

        // então
        Map<String, Object> c = corpo(jwt);
        assertThat(c).containsEntry("sub", "test-usuario").containsEntry("jti", "test-jti")
                .containsEntry("roles", List.of("USER"));
        assertThat(((Number) c.get("iat")).longValue()).isEqualTo(TestClock.INICIO.getEpochSecond());
        assertThat(((Number) c.get("exp")).longValue()).isEqualTo(TestClock.INICIO.plusSeconds(600).getEpochSecond());
    }

    @Test
    void deve_declarar_alg_none_e_assinatura_vazia_quando_forja_o_ataque_none() {
        // quando
        String jwt = JwtForge.algNone(claims);

        // então
        assertThat(cabecalho(jwt)).containsEntry("alg", "none");
        assertThat(jwt.split("\\.", -1)).hasSize(3);
        assertThat(jwt.split("\\.", -1)[2]).isEmpty();
    }

    @Test
    void deve_assinar_hmac_com_a_chave_publica_quando_forja_a_confusao_de_algoritmo() throws Exception {
        // quando
        String jwt = JwtForge.hs256ComChavePublica(par, "test-kid-1", claims);

        // então
        String[] p = jwt.split("\\.");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(par.getPublic().getEncoded(), "HmacSHA256"));
        byte[] esperado = mac.doFinal((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(cabecalho(jwt)).containsEntry("alg", "HS256");
        assertThat(Base64.getUrlDecoder().decode(p[2])).isEqualTo(esperado);
    }

    @Test
    void deve_trocar_um_unico_bit_e_invalidar_a_assinatura_quando_adultera() {
        // dado
        String valido = JwtForge.assinadoEs256(par, "test-kid-1", claims);

        // quando
        String adulterado = JwtForge.comAssinaturaAdulterada(valido);

        // então
        byte[] a = Base64.getUrlDecoder().decode(valido.split("\\.")[2]);
        byte[] b = Base64.getUrlDecoder().decode(adulterado.split("\\.")[2]);
        int diferentes = 0;
        for (int i = 0; i < a.length; i++) {
            diferentes += Integer.bitCount((a[i] ^ b[i]) & 0xff);
        }
        assertThat(diferentes).isEqualTo(1);
        assertThat(Arrays.equals(valido.split("\\.", 3), adulterado.split("\\.", 3))).isFalse();
        assertThat(valido.split("\\.")[0]).isEqualTo(adulterado.split("\\.")[0]);
        assertThat(JwtForge.verificaEs256(par, adulterado)).isFalse();
    }

    @Test
    void deve_aceitar_claims_ausentes_quando_o_teste_omite_sub_e_jti() {
        // dado
        Map<String, Object> sem = new java.util.LinkedHashMap<>(claims);
        sem.remove("sub");
        sem.remove("jti");

        // quando
        String jwt = JwtForge.assinadoEs256(par, "test-kid-1", sem);

        // então
        assertThat(corpo(jwt)).doesNotContainKeys("sub", "jti").containsKey("exp");
        assertThat(JwtForge.verificaEs256(par, jwt)).isTrue();
    }

    @Test
    void deve_manter_a_assinatura_original_quando_troca_o_corpo() {
        // prova: o forjador do payload alterado · mata: helper que reassina e deixa o teste de adulteração vazio
        String valido = JwtForge.assinadoEs256(par, "test-kid-1", claims);
        Map<String, Object> outras = new java.util.LinkedHashMap<>(claims);
        outras.put("sub", "test-outro");

        String trocado = JwtForge.comCorpoTrocado(valido, outras);

        assertThat(corpo(trocado)).containsEntry("sub", "test-outro");
        assertThat(trocado.split("\\.")[2]).isEqualTo(valido.split("\\.")[2]);
        assertThat(JwtForge.verificaEs256(par, trocado)).isFalse();
    }

    @Test
    void deve_forjar_as_assinaturas_em_der_e_zerada_quando_pedido() {
        // prova: os dois ataques de formato são o que dizem ser · mata: helper que devolve R||S válido
        String der = JwtForge.comAssinaturaEmDer(par, "test-kid-1", claims);
        String zerada = JwtForge.comAssinaturaZerada(JwtForge.assinadoEs256(par, "test-kid-1", claims));

        assertThat(Base64.getUrlDecoder().decode(der.split("\\.")[2])[0]).isEqualTo((byte) 0x30);
        assertThat(Base64.getUrlDecoder().decode(zerada.split("\\.")[2])).hasSize(64).containsOnly((byte) 0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cabecalho(String jwt) {
        return (Map<String, Object>) new Yaml().load(new String(
                Base64.getUrlDecoder().decode(jwt.split("\\.", -1)[0]), StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> corpo(String jwt) {
        return (Map<String, Object>) new Yaml().load(new String(
                Base64.getUrlDecoder().decode(jwt.split("\\.", -1)[1]), StandardCharsets.UTF_8));
    }

}
